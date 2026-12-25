package apptive.fin.user.dto;

import jakarta.validation.constraints.Pattern;

// 부분 수정: null인 필드는 바꾸지 않는다. 그래서 이름은 null을 허용하고 공백만 막는다.
// 이메일은 인증을 거쳐야 하므로 여기서 받지 않고 EmailVerificationService에서만 바꾼다.
public record UserUpdateRequestDto (

    @Pattern(regexp = ".*\\S.*", message = "이름은 공백일 수 없습니다.")
    String name

    ){
}
