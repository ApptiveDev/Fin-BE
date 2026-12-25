package apptive.fin.user.entity;

import apptive.fin.global.entity.BaseTimeEntity;
import apptive.fin.user.UserRole;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.Objects;

@Entity
@Table(name = "users", uniqueConstraints = {
        @UniqueConstraint(name = "uq_users_provider_account", columnNames = {"provider", "provider_id"})
})
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "email", length = 255)
    private String email;

    // 소셜 계정이 인증해 준 이메일. 알림 받을 이메일(email)을 바꿔도 그대로 남는다.
    @Column(name = "account_email", length = 255)
    private String accountEmail;

    @Column(name = "provider", length = 50, nullable = false)
    private String provider;

    @Column(name = "provider_id", length = 255, nullable = false)
    private String providerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "user_role", nullable = false, length = 50)
    private UserRole userRole = UserRole.BEFORE_AGREED;

    @Column(name = "email_verified", nullable = false)
    private boolean emailVerified = false;

    @Builder
    public User(String name, String email, String provider, String providerId, UserRole userRole) {
        this.name = name;
        this.email = email;
        this.provider = provider;
        this.providerId = providerId;
        this.userRole = userRole != null ? userRole : UserRole.BEFORE_AGREED;
    }


    public String getOAuthIdentifier() {
        return provider + "_" + providerId;
    }

    public void updateUserRole(UserRole userRole) {
        this.userRole = userRole;
    }

    public void updateName(String name) {
        this.name = name;
    }
    // 인증은 주소에 대한 것이므로 주소가 바뀌면 다시 인증해야 한다
    public void updateEmail(String email) {
        if (!Objects.equals(this.email, email)) {
            this.emailVerified = false;
        }
        this.email = email;
    }

    public void updateAccountEmail(String accountEmail) {
        this.accountEmail = accountEmail;
    }

    public void verifyEmail() {
        this.emailVerified = true;
    }

    public void unverifyEmail() {
        this.emailVerified = false;
    }
}
