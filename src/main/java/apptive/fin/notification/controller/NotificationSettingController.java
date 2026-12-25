package apptive.fin.notification.controller;

import apptive.fin.auth.security.AuthUserDetails;
import apptive.fin.notification.dto.NotificationSettingRequest;
import apptive.fin.notification.dto.NotificationSettingResponse;
import apptive.fin.notification.service.NotificationSettingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Tag(name = "Notification Settings", description = "알림 설정 API")
@RestController
@RequestMapping("/notifications/settings")
@RequiredArgsConstructor
public class NotificationSettingController {

    private final NotificationSettingService notificationSettingService;

    @Operation(summary = "알림 설정 등록", description = "새로운 알림 설정을 등록하고 스케줄을 생성합니다. 마감 알림은 마감 7일·3일·1일 전, 시작 알림은 시작 전날과 당일, 만기 알림은 만기 30일·7일 전에 발송되며, 이미 지난 시점은 건너뜁니다. 시작 알림 시점이 모두 지났으면 마감 알림으로 설정되고, 응답의 notificationType이 DEADLINE입니다.")
    @PostMapping
    public ResponseEntity<NotificationSettingResponse> createSetting(
            @AuthenticationPrincipal AuthUserDetails userDetails,
            @Valid @RequestBody NotificationSettingRequest request
    ) {
        NotificationSettingResponse response = notificationSettingService.createSetting(userDetails.getId(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @Operation(summary = "알림 설정 목록 조회", description = "사용자의 알림 설정을 조회합니다. 발송이 모두 끝난 알림은 빠집니다.")
    @GetMapping
    public ResponseEntity<List<NotificationSettingResponse>> getSettings(
            @AuthenticationPrincipal AuthUserDetails userDetails
    ) {
        List<NotificationSettingResponse> responses = notificationSettingService.getSettings(userDetails.getId());
        return ResponseEntity.ok(responses);
    }

    @Operation(summary = "알림 설정 상세 조회", description = "특정 알림 설정의 상세 정보를 조회합니다.")
    @GetMapping("/{settingId}")
    public ResponseEntity<NotificationSettingResponse> getSetting(
            @AuthenticationPrincipal AuthUserDetails userDetails,
            @PathVariable Long settingId
    ) {
        NotificationSettingResponse response = notificationSettingService.getSetting(userDetails.getId(), settingId);
        return ResponseEntity.ok(response);
    }

    @Operation(summary = "알림 설정 삭제", description = "알림 설정과 관련 스케줄을 삭제합니다.")
    @DeleteMapping("/{settingId}")
    public ResponseEntity<Void> deleteSetting(
            @AuthenticationPrincipal AuthUserDetails userDetails,
            @PathVariable Long settingId
    ) {
        notificationSettingService.deleteSetting(userDetails.getId(), settingId);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "알림 설정 토글", description = "알림 설정의 활성화/비활성화 상태를 토글합니다.")
    @PatchMapping("/{settingId}/toggle")
    public ResponseEntity<NotificationSettingResponse> toggleSetting(
            @AuthenticationPrincipal AuthUserDetails userDetails,
            @PathVariable Long settingId
    ) {
        NotificationSettingResponse response = notificationSettingService.toggleSetting(userDetails.getId(), settingId);
        return ResponseEntity.ok(response);
    }
}
