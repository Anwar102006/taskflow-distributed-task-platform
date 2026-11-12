package com.taskflow.infrastructure.security;

import com.taskflow.application.TaskFlowPrincipal;
import com.taskflow.domain.model.TaskFlowRole;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.Collection;
import java.util.Objects;

/**
 * Authenticated Spring Security token backed by a validated {@link TaskFlowPrincipal}.
 */
public class ApiKeyAuthenticationToken extends AbstractAuthenticationToken {

    private final TaskFlowPrincipal principal;

    public ApiKeyAuthenticationToken(TaskFlowPrincipal principal) {
        super(toAuthorities(Objects.requireNonNull(principal, "principal cannot be null")));
        this.principal = principal;
        setAuthenticated(true);
    }

    @Override
    public Object getCredentials() {
        return "";
    }

    @Override
    public TaskFlowPrincipal getPrincipal() {
        return principal;
    }

    @Override
    public String getName() {
        return principal.clientName();
    }

    private static Collection<? extends GrantedAuthority> toAuthorities(TaskFlowPrincipal principal) {
        return principal.roles().stream()
                .map(TaskFlowRole::name)
                .map(SimpleGrantedAuthority::new)
                .toList();
    }
}

