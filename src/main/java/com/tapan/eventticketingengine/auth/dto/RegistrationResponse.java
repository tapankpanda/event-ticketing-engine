package com.tapan.eventticketingengine.auth.dto;

import com.tapan.eventticketingengine.user.enums.UserRole;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

public record RegistrationResponse(

        Long id,

        String fullName,

        String email,

        @Schema(
                implementation = String.class,
                description = "Role assigned to the newly registered account. Public registration always assigns CUSTOMER.",
                allowableValues = {"CUSTOMER"},
                example = "CUSTOMER"
        )
        UserRole role,

        Instant createdAt
) {
}
