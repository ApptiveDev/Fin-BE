package apptive.fin.search.service;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

// 추천 실행은 DB에 남지 않아 지표로 센다. 재조회도 한 번으로 세고, 실패한 요청은 세지 않는다.
// 기동 때 0으로 등록해 두어야 배포 후 첫 실행도 증가량에 잡힌다.
@Component
public class RecommendationMetrics {

    private final Counter requests;

    public RecommendationMetrics(MeterRegistry meterRegistry) {
        this.requests = Counter.builder("fin.recommendation.requests")
                .description("성공한 추천 실행 수")
                .register(meterRegistry);
    }

    public void countRequest() {
        requests.increment();
    }
}
