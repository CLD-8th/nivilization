package com.nivilization.server.admin;

import com.nivilization.server.common.error.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/deployment-lock")
public class DeploymentLockController {

    private final DeploymentLockService deploymentLockService;

    public DeploymentLockController(DeploymentLockService deploymentLockService) {
        this.deploymentLockService = deploymentLockService;
    }

    // API-ADM-003
    @PutMapping
    ResponseEntity<ApiResponse.Success<DeploymentLockResponse>> update(
            @Valid @RequestBody DeploymentLockRequest request) {
        return ResponseEntity.ok(
                ApiResponse.ok(deploymentLockService.update(request)));
    }
}
