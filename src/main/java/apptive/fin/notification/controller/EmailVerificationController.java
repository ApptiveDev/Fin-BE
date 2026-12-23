package apptive.fin.notification.controller;

import apptive.fin.auth.security.AuthUserDetails;
import apptive.fin.notification.NotificationProperties;
import apptive.fin.notification.dto.EmailStatusResponse;
import apptive.fin.notification.dto.ResendVerificationRequest;
import apptive.fin.notification.dto.ResendVerificationResponse;
import apptive.fin.notification.dto.SendVerificationRequest;
import apptive.fin.notification.dto.SendVerificationResponse;
import apptive.fin.notification.service.EmailVerificationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.net.URI;

@Tag(name = "Email Verification", description = "이메일 인증 API")
@RestController
@RequestMapping("/notifications/email")
@RequiredArgsConstructor
public class EmailVerificationController {

    private final EmailVerificationService emailVerificationService;
    private final NotificationProperties properties;

    @Operation(summary = "알림 받을 이메일 상태", description = "등록된 이메일, 인증 여부, 인증을 기다리는 이메일을 조회합니다.")
    @GetMapping
    public EmailStatusResponse getStatus(@AuthenticationPrincipal AuthUserDetails userDetails) {
        return emailVerificationService.getEmailStatus(userDetails.getId());
    }

    @Operation(summary = "인증 이메일 발송", description = "알림 받을 이메일로 인증 메일을 보냅니다. 소셜 계정 이메일이나 이미 인증된 이메일이면 메일 없이 바로 적용하고 verified가 true입니다.")
    @PostMapping("/send-verification")
    public SendVerificationResponse sendVerification(
            @AuthenticationPrincipal AuthUserDetails userDetails,
            @Valid @RequestBody SendVerificationRequest request
    ) {
        return new SendVerificationResponse(
                emailVerificationService.sendVerificationEmail(userDetails.getId(), request.email()));
    }

    @Operation(summary = "인증 이메일 재발송 (로그인 불필요)", description = "받은 인증 링크의 토큰으로 같은 주소에 인증 메일을 다시 보냅니다. 1분에 1번만 가능합니다.")
    @PostMapping("/resend-verification")
    public ResendVerificationResponse resendVerification(@Valid @RequestBody ResendVerificationRequest request) {
        return new ResendVerificationResponse(emailVerificationService.resendByToken(request.token()));
    }

    @Operation(summary = "이메일 인증", description = "토큰을 검증하여 이메일 인증을 완료합니다.")
    @GetMapping("/verify")
    public ResponseEntity<Void> verify(@RequestParam String token) {
        emailVerificationService.verifyEmail(token);
        String redirectUrl = properties.frontendBaseUrl() + "/verify-success";
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(redirectUrl))
                .build();
    }
}
