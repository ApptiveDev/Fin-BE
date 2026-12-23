-- 소셜 계정이 인증해 준 이메일. 알림 받을 이메일을 바꿨다가 이 주소로 되돌리면 다시 인증하지 않는다.
-- 지금 users.email이 계정 이메일인지는 알 수 없어 채우지 않고, 다음 로그인 때 채운다.
ALTER TABLE users ADD COLUMN account_email VARCHAR(255);

-- 탈퇴하면 발송 이력(이메일 주소 포함)도 함께 지운다.
ALTER TABLE email_send_log ADD COLUMN user_id BIGINT REFERENCES users(id) ON DELETE CASCADE;

UPDATE email_send_log l
SET user_id = s.user_id
FROM notification_schedule ns
JOIN notification_setting s ON s.id = ns.setting_id
WHERE ns.id = l.schedule_id;

UPDATE email_send_log l
SET user_id = (SELECT min(ev.user_id) FROM email_verification ev WHERE ev.email = l.to_email)
WHERE l.user_id IS NULL AND l.mail_type = 'VERIFICATION';

CREATE INDEX idx_email_send_log_user_id ON email_send_log(user_id);
