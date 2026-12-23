package apptive.fin.notification.service;

import apptive.fin.global.error.BusinessException;
import apptive.fin.notification.NotificationErrorCode;
import apptive.fin.notification.dto.NotificationGlobalResponse;
import apptive.fin.notification.entity.NotificationGlobal;
import apptive.fin.notification.entity.PausedReason;
import apptive.fin.notification.repository.NotificationGlobalRepository;
import apptive.fin.user.entity.User;
import apptive.fin.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 마이페이지 전체 알림 켜기/끄기. 메일의 전체 수신거부와 같은 상태를 쓰고, 설정해 둔 알림은 지우지 않는다. */
@Service
@RequiredArgsConstructor
public class NotificationGlobalService {

    private final NotificationGlobalRepository globalRepository;
    private final UserRepository userRepository;

    @Transactional(readOnly = true)
    public NotificationGlobalResponse get(Long userId) {
        String email = getUser(userId).getEmail();
        return globalRepository.findByEmail(email)
                .map(NotificationGlobalService::toResponse)
                .orElseGet(() -> new NotificationGlobalResponse(true, null));
    }

    @Transactional
    public NotificationGlobalResponse update(Long userId, boolean enabled) {
        User user = getUser(userId);
        // 이메일 단위 상태라, 확인되지 않은 주소로 남의 수신거부를 풀거나 걸 수 없게 한다
        if (user.getEmail() == null || !user.isEmailVerified()) {
            throw new BusinessException(NotificationErrorCode.VERIFIED_EMAIL_REQUIRED);
        }
        NotificationGlobal global = globalRepository.findByEmail(user.getEmail())
                .orElseGet(() -> globalRepository.save(
                        NotificationGlobal.builder().email(user.getEmail()).build()));
        if (enabled) {
            global.resume();
        } else if (global.isEnabled()) {
            global.pause(PausedReason.MYPAGE);
        }
        return toResponse(global);
    }

    private User getUser(Long userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(NotificationErrorCode.USER_NOT_FOUND));
    }

    private static NotificationGlobalResponse toResponse(NotificationGlobal global) {
        return new NotificationGlobalResponse(global.isEnabled(), global.getPausedReason());
    }
}
