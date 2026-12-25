package apptive.fin.notification.controller;

import apptive.fin.auth.security.AuthUserDetails;
import apptive.fin.notification.dto.NotificationGlobalRequest;
import apptive.fin.notification.dto.NotificationGlobalResponse;
import apptive.fin.notification.service.NotificationGlobalService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Notification Global", description = "전체 알림 켜기/끄기 API")
@RestController
@RequestMapping("/notifications/global")
@RequiredArgsConstructor
public class NotificationGlobalController {

    private final NotificationGlobalService notificationGlobalService;

    @Operation(summary = "전체 알림 상태 조회", description = "메일에서 전체 수신거부한 경우도 enabled가 false입니다.")
    @GetMapping
    public NotificationGlobalResponse get(@AuthenticationPrincipal AuthUserDetails userDetails) {
        return notificationGlobalService.get(userDetails.getId());
    }

    @Operation(summary = "전체 알림 켜기/끄기", description = "설정해 둔 알림은 그대로 두고 발송만 멈추거나 다시 시작합니다. 다시 켜도 지난 알림은 보내지 않습니다. 인증된 이메일이 있어야 합니다.")
    @PutMapping
    public NotificationGlobalResponse update(
            @AuthenticationPrincipal AuthUserDetails userDetails,
            @Valid @RequestBody NotificationGlobalRequest request
    ) {
        return notificationGlobalService.update(userDetails.getId(), request.enabled());
    }
}
