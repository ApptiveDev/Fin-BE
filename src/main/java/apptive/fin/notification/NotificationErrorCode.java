package apptive.fin.notification;

import apptive.fin.global.error.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum NotificationErrorCode implements ErrorCode {

    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "001", "사용자를 찾을 수 없습니다."),
    INVALID_TOKEN(HttpStatus.BAD_REQUEST, "002", "유효하지 않거나 만료된 인증 토큰입니다."),
    RESEND_COOLDOWN(HttpStatus.TOO_MANY_REQUESTS, "003", "1분 후에 다시 시도해주세요."),
    EMAIL_SEND_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "004", "이메일 발송에 실패했습니다."),
    ALREADY_VERIFIED(HttpStatus.BAD_REQUEST, "005", "이미 인증된 이메일입니다."),
    INVALID_UNSUBSCRIBE_SIGNATURE(HttpStatus.BAD_REQUEST, "006", "잘못된 수신거부 요청입니다."),
    EMAIL_UNSUBSCRIBED(HttpStatus.BAD_REQUEST, "007", "수신거부된 이메일입니다."),
    SETTING_NOT_FOUND(HttpStatus.NOT_FOUND, "008", "알림 설정을 찾을 수 없습니다."),
    SETTING_ALREADY_EXISTS(HttpStatus.CONFLICT, "009", "이미 등록된 알림 설정입니다."),
    INVALID_DEADLINE_DATE(HttpStatus.BAD_REQUEST, "010", "마감일은 오늘 이후여야 합니다."),
    TARGET_NOT_FOUND(HttpStatus.NOT_FOUND, "011", "대상을 찾을 수 없습니다."),
    NO_REMAINING_SEND_DATE(HttpStatus.BAD_REQUEST, "012", "남은 알림 발송 시점이 없어 설정할 수 없습니다."),
    UNSUPPORTED_NOTIFICATION(HttpStatus.BAD_REQUEST, "013", "아직 지원하지 않는 알림입니다."),
    JOINED_PRODUCT_NOT_FOUND(HttpStatus.NOT_FOUND, "014", "가입 상품을 찾을 수 없습니다."),
    JOINED_PRODUCT_ALREADY_EXISTS(HttpStatus.CONFLICT, "015", "이미 등록한 가입 상품입니다."),
    JOINED_PRODUCT_NOT_FAVORITE(HttpStatus.BAD_REQUEST, "016", "찜한 상품만 가입 상품으로 등록할 수 있습니다."),
    INVALID_START_DATE(HttpStatus.BAD_REQUEST, "017", "가입일은 최근 5년 안의 날짜여야 하며 미래일 수 없습니다."),
    INVALID_TERM_MONTHS(HttpStatus.BAD_REQUEST, "018", "저축 기간은 1, 3, 6, 12, 24, 36개월 중에서 선택해야 합니다."),
    START_DATE_REQUIRED(HttpStatus.BAD_REQUEST, "019", "시작 알림에는 신청 시작일이 필요합니다."),
    VERIFICATION_LINK_EXPIRED(HttpStatus.BAD_REQUEST, "020", "인증 링크가 만료됐습니다. 인증 메일을 다시 받아 주세요."),
    VERIFICATION_CANCELED(HttpStatus.BAD_REQUEST, "021", "7일 동안 인증하지 않아 알림 신청이 취소됐습니다."),
    NOTIFICATION_LIMIT_EXCEEDED(HttpStatus.BAD_REQUEST, "022", "알림은 최대 30개까지 설정할 수 있습니다."),
    VERIFIED_EMAIL_REQUIRED(HttpStatus.BAD_REQUEST, "023", "이메일을 먼저 인증해 주세요."),
    VERIFICATION_SEND_LIMIT(HttpStatus.TOO_MANY_REQUESTS, "024", "인증 메일을 너무 많이 요청했습니다. 잠시 후 다시 시도해 주세요."),
    ;

    private final String codePrefix = "N";
    private final HttpStatus httpStatus;
    private final String errNum;
    private final String message;
}
