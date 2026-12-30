-- 운영진이 보낸 요청 중 실패한 것. 이메일과 요청 내용은 저장하지 않는다.
-- 정의는 docs/implementation/monitoring.md 참고.
CREATE TABLE operator_request_failure (
    id BIGSERIAL PRIMARY KEY,
    operator_name VARCHAR(100) NOT NULL,
    request VARCHAR(300) NOT NULL,
    status INT NOT NULL,
    error_code VARCHAR(50),
    reason VARCHAR(500),
    exception VARCHAR(300),
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);

CREATE INDEX idx_operator_request_failure_occurred_at ON operator_request_failure(occurred_at);
