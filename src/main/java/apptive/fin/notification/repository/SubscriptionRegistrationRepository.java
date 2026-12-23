package apptive.fin.notification.repository;

import apptive.fin.notification.entity.SubscriptionRegistration;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface SubscriptionRegistrationRepository extends JpaRepository<SubscriptionRegistration, Long> {

    @Query("""
            SELECT r FROM SubscriptionRegistration r
            JOIN FETCH r.product
            LEFT JOIN FETCH r.productProperty pp
            LEFT JOIN FETCH pp.provider
            WHERE r.user.id = :userId
            ORDER BY r.maturityDate, r.id
            """)
    List<SubscriptionRegistration> findAllByUserIdWithProduct(@Param("userId") Long userId);

    Optional<SubscriptionRegistration> findByIdAndUserId(Long id, Long userId);

    boolean existsByUserIdAndProductId(Long userId, Long productId);
}
