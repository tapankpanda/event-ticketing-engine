package com.tapan.eventticketingengine.auth.controller;

import com.tapan.eventticketingengine.auth.dto.LoginRequest;
import com.tapan.eventticketingengine.auth.dto.LoginResponse;
import com.tapan.eventticketingengine.auth.dto.RegisterRequest;
import com.tapan.eventticketingengine.auth.dto.RegistrationResponse;
import com.tapan.eventticketingengine.auth.service.LoginService;
import com.tapan.eventticketingengine.auth.service.RegistrationService;
import com.tapan.eventticketingengine.common.exception.ApiErrorResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final RegistrationService registrationService;
    private final LoginService loginService;

    public AuthController(RegistrationService registrationService,
                          LoginService loginService) {
        this.registrationService = registrationService;
        this.loginService = loginService;
    }

    @Operation(
            summary = "Register a customer",
            description = """
                Registers a new customer account.
                Public registration always assigns the CUSTOMER role.
                """,
            responses = {
                    @ApiResponse(
                            responseCode = "201",
                            description = "Customer account successfully registered"
                    ),
                    @ApiResponse(
                            responseCode = "400",
                            description = "Request validation failed or invalid request body",
                            content = @Content(
                                    schema = @Schema(
                                            implementation = ApiErrorResponse.class
                                    )
                            )
                    ),
                    @ApiResponse(
                            responseCode = "409",
                            description = "An account with this email address already exists",
                            content = @Content(
                                    schema = @Schema(
                                            implementation = ApiErrorResponse.class
                                    )
                            )
                    )
            }
    )
    @PostMapping("/register")
    public ResponseEntity<RegistrationResponse> register(
            @Valid @RequestBody RegisterRequest request
    ){
        RegistrationResponse response = registrationService.register(request);

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(response);
    }

    @Operation(
            summary = "Authenticate a user",
            description = """
                Authenticates a user using their email address and password.
                Returns a JWT access token when authentication succeeds.
                """,
            responses = {
                    @ApiResponse(
                            responseCode = "200",
                            description = "Authentication successful"
                    ),
                    @ApiResponse(
                            responseCode = "400",
                            description = "Request validation failed or invalid request body",
                            content = @Content(
                                    schema = @Schema(
                                            implementation = ApiErrorResponse.class
                                    )
                            )
                    ),
                    @ApiResponse(
                            responseCode = "401",
                            description = "Invalid email or password",
                            content = @Content(
                                    schema = @Schema(
                                            implementation = ApiErrorResponse.class
                                    )
                            )
                    )
            }
    )
    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(
            @Valid @RequestBody LoginRequest request
    ) {
        LoginResponse response = loginService.login(request);

        return ResponseEntity.ok(response);
    }
}
