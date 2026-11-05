# TaskFlow: Security Architecture & S3 Artifact Storage Design

**Document Version:** 1.4.5  
**Status:** Architecture Revision 1.4.5 — Final Cancellation and Documentation Consistency Audit  
**Author:** Principal Backend Engineer & Distributed Systems Architect  
**Project:** TaskFlow - Distributed Task Processing and Automation Platform  

---

## 1. Security Architecture & Threat Modeling

Distributed asynchronous task platforms accept dynamic payloads, execute background jobs, and manage binary files. Securing this environment requires strict zero-trust principles.

### 1.1 STRIDE Threat Analysis & Defenses

| Threat Category | Potential Attack Vector | TaskFlow Defense Mechanism |
| :--- | :--- | :--- |
| **Spoofing** | Rogue service submits unauthorized tasks claiming identity of another tenant. | Cryptographic API keys with salted SHA-256 hashing; constant-time matching; tenant scoping. |
| **Tampering** | Man-in-the-middle alters task payloads, results, or binary artifacts. | TLS 1.3 enforced; SHA-256 checksums stored with all S3 artifacts and validated on read. |
| **Repudiation** | Client disputes creating a task or worker denies dropping an execution. | Immutable execution logs in `task_executions` and `tasks.created_by` audit attributes. |
| **Information Disclosure** | Tenant accesses another tenant's tasks or proprietary artifacts. | Strict tenant scoping on all API queries; pre-signed URLs locked to specific S3 object keys. |
| **Denial of Service** | Malicious actor floods system with multi-gigabyte payloads or infinite loops. | 1MB payload ceiling; semaphore-bounded concurrency; configurable task execution timeouts. |
| **Elevation of Privilege** | Standard client accesses administrative DLQ replay or worker draining endpoints. | Spring Security method authorization (`@PreAuthorize("hasRole('ADMIN')")`). |

---

## 2. API Key Authentication & Credential Verification Design

*Note on Revision 1.1:* The API key design has been reconciled with the relational schema. It implements high-entropy random secrets, key prefix indexing, random per-key salts, SHA-256 hashing, and constant-time verification.

### 2.1 API Key Structure
API keys follow the industry-standard structured format:
```text
tf_live_k7b9a8f21cde_dGhpcy1pcy1hLXNlY3VyZS1yYW5kb20tc2VjcmV0
───────  ────────────  ──────────────────────────────────────────
Prefix     Key Prefix                  Secret Token
(Static) (12 char hex)           (32 random bytes, Base64URL)
```
- **Entropy:** Secret token contains 256 bits of cryptographic entropy generated via `java.security.SecureRandom`.
- **Key Prefix (`k7b9a8f21cde`):** Used strictly for fast, indexed B-Tree database lookup.

### 2.2 Database Storage Representation
Plaintext API keys are **never** stored in the database. The `api_keys` table stores:

```sql
CREATE TABLE api_keys (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    key_prefix VARCHAR(16) NOT NULL,
    salt VARCHAR(32) NOT NULL,
    secret_hash VARCHAR(64) NOT NULL UNIQUE,
    client_name VARCHAR(128) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    roles VARCHAR(255) NOT NULL DEFAULT 'ROLE_CLIENT',
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CLOCK_TIMESTAMP(),
    expires_at TIMESTAMPTZ
);

CREATE INDEX idx_api_keys_prefix ON api_keys (key_prefix) WHERE is_active = TRUE;
```

### 2.3 Verification Algorithm & Constant-Time Comparison
When an incoming request passes `X-API-Key`:
1. Parse the key string into `keyPrefix` and `secretToken`. If format is invalid, reject with HTTP 401.
2. Query the database using the indexed prefix:
   ```sql
   SELECT id, salt, secret_hash, client_name, tenant_id, roles, expires_at
   FROM api_keys
   WHERE key_prefix = :keyPrefix AND is_active = TRUE;
   ```
3. **Timing Attack Protection:**
   - If no record is found, execute a dummy hash calculation against a static salt to match execution time before returning HTTP 401.
4. If record is found:
   - Compute candidate hash: $\text{CandidateHash} = \text{SHA-256}(\text{salt} \parallel \text{secretToken})$.
   - Compare stored hash with candidate hash using constant-time byte comparison:
     ```java
     boolean matches = MessageDigest.isEqual(
         storedSecretHash.getBytes(StandardCharsets.UTF_8),
         candidateHash.getBytes(StandardCharsets.UTF_8)
     );
     ```
   - Verify `expires_at IS NULL OR expires_at > CLOCK_TIMESTAMP()`.
   - If valid, populate `SecurityContextHolder` with `TaskFlowPrincipal(tenantId, clientName, roles)`.

```mermaid
sequenceDiagram
    autonumber
    actor Client as API Client
    participant Filter as ApiKeyAuthFilter
    participant DB as PostgreSQL (api_keys)
    participant Sec as SecurityContextHolder

    Client->>Filter: Request (Header: X-API-Key: tf_live_prefix_secret)
    Filter->>Filter: Parse prefix & secret
    Filter->>DB: SELECT * FROM api_keys WHERE key_prefix = :prefix AND is_active = true
    
    alt Prefix Not Found
        DB-->>Filter: Empty Result
        Filter->>Filter: Execute Dummy Constant-Time Hash (Prevents Timing Attacks)
        Filter-->>Client: HTTP 401 Unauthorized
    else Prefix Found
        DB-->>Filter: Return salt, secret_hash, tenant_id, roles
        Filter->>Filter: Compute SHA-256(salt + secret)
        Filter->>Filter: MessageDigest.isEqual(storedHash, computedHash)
        alt Hash Valid & Not Expired
            Filter->>Sec: Set Principal & GrantedAuthorities
            Filter->>Filter: Proceed to Controller
        else Hash Mismatch or Expired
            Filter-->>Client: HTTP 401 Unauthorized
        end
    end
```

### 2.4 Key Lifecycle, Scoping & Rotation
- **Revocation:** Setting `is_active = FALSE` revokes a key immediately without database deletion.
- **Graceful Rotation:** A client can possess two active keys concurrently during a rotation grace period. Once the new key is deployed upstream, the old key is deactivated.
- **Tenant Isolation:** Every API key is bound to a `tenant_id`. All task submissions inherit this `tenant_id`, and queries enforce tenant boundary filtering.

### 2.5 Secure Initial Administrator Provisioning
To strictly obey the rule of **Never Storing Hardcoded Secrets in Source Code or Git**:
1. When TaskFlow boots, an application startup hook checks if any active administrator key exists.
2. If no admin key exists (first-time deployment):
   - The platform securely generates a random 256-bit admin secret and unique prefix.
   - Computes a random 128-bit salt and salted SHA-256 hash.
   - Commits the record to `api_keys` with `roles = 'ROLE_ADMIN'`.
   - Outputs the plaintext key **EXACTLY ONCE** to the secure startup console:
     ```text
     ========================================================================================
     [TASKFLOW BOOTSTRAP] Initial Administrator API Key Generated:
     Key: tf_live_adm7a9f123bc_8F3kLm9Q2xVbN7pRtYu1IoP4aSdFgHjK
     STORE THIS KEY IN A SECURE VAULT. IT WILL NOT BE DISPLAYED AGAIN.
     ========================================================================================
     ```
3. Alternatively, administrators can be provisioned via an offline CLI utility (`java -jar taskflow.jar --provision-admin --name "OpsLead"`).

---

## 3. Input Validation & Sensitive Payload Masking

### 3.1 Bean Validation
- Request body size limit: 1 MB enforced at Tomcat/Spring Web level.
- Payloads exceeding 1 MB must upload binary data directly to S3 and pass the S3 URI in the task payload.
- Field-level validation: `@Size`, `@Pattern`, `@NotNull` enforced on all DTOs.

### 3.2 Sensitive Data Masking in Logs
All logs are emitted as structured JSON. A custom Logback layout masks sensitive keys (`password`, `token`, `secret`, `authorization`, `creditCard`) using regex pattern replacers before emitting to stdout.

---

## 4. Artifact Storage Architecture (AWS S3 / MinIO)

### 4.1 S3 Storage Topology
Artifacts are stored under a deterministic hierarchy:
```text
s3://taskflow-artifacts-{env}/
└── artifacts/
    └── {tenantId}/
        └── {taskId}/
            └── {executionId}/
                └── {checksum_sha256}-{fileName}
```

### 4.2 Pre-Signed URL Architecture (Zero-Proxy Download)
Application servers never proxy binary artifact downloads through Spring Boot heap memory:
1. Client requests artifact download: `GET /api/v1/tasks/{taskId}/artifacts/{artifactId}/download`.
2. Controller authenticates client and verifies tenant ownership.
3. Controller invokes `S3ArtifactStorageService.generatePresignedUrl(s3Key, Duration.ofMinutes(15))`.
4. Returns HTTP 302 Redirect to the S3 Pre-Signed GET URL, or HTTP 200 with `{ "downloadUrl": "..." }`.
5. Client downloads directly from AWS S3, utilizing AWS network bandwidth and zero application server memory.
