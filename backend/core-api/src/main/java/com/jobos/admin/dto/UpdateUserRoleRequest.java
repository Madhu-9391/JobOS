package com.jobos.admin.dto;

import com.jobos.auth.entity.User;
import jakarta.validation.constraints.NotNull;

public record UpdateUserRoleRequest(
        @NotNull User.Role role
) {
}
