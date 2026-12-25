package apptive.fin.notification.entity;

import apptive.fin.global.entity.BaseTimeEntity;
import apptive.fin.search.entity.Product;
import apptive.fin.search.entity.ProductProperty;
import apptive.fin.user.entity.User;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

/** 유저가 직접 등록한 가입 상품. 같은 상품은 한 번만 등록할 수 있다. */
@Entity
@Table(name = "subscription_registration",
        uniqueConstraints = @UniqueConstraint(columnNames = {"user_id", "product_id"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SubscriptionRegistration extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    // 등록할 때 찜 목록에서 고른 옵션. 수집에서 옵션이 지워지면 null이 된다.
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "product_property_id")
    private ProductProperty productProperty;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "term_months", nullable = false)
    private int termMonths;

    @Column(name = "maturity_date", nullable = false)
    private LocalDate maturityDate;

    @Column(name = "deposit_amount")
    private Long depositAmount;

    @Builder
    public SubscriptionRegistration(User user, ProductProperty productProperty, LocalDate startDate, int termMonths) {
        this.user = user;
        this.product = productProperty.getProduct();
        this.productProperty = productProperty;
        changePeriod(startDate, termMonths);
    }

    /** 만기 수익률 계산에 쓰는 예치 금액(적금은 월 납입액). null이면 기존 값을 유지한다. */
    public void changeDepositAmount(Long depositAmount) {
        if (depositAmount != null) {
            this.depositAmount = depositAmount;
        }
    }

    /** 만기 = 가입일 + 저축 기간. 같은 날짜가 없으면 그 달 말일이고, 휴일은 보정하지 않는다. */
    public void changePeriod(LocalDate startDate, int termMonths) {
        this.startDate = startDate;
        this.termMonths = termMonths;
        this.maturityDate = startDate.plusMonths(termMonths);
    }
}
