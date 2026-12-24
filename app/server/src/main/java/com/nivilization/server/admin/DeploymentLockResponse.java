package com.nivilization.server.admin;

public record DeploymentLockResponse(
        boolean locked,
        String reason,
        long changedAt
) {
}
