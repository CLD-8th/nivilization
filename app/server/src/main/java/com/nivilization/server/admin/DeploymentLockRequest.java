package com.nivilization.server.admin;

import jakarta.validation.constraints.NotNull;

public record DeploymentLockRequest(
        @NotNull Boolean locked,
        String reason
) {
}
