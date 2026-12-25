-- 가입 상품 등록 API(B2-06)에 맞춰 V16의 subscription_registration을 보완한다.

-- 찜과 수익률 계산기는 옵션(product_properties) 단위라 등록할 때 고른 옵션을 함께 저장한다.
-- 수집 과정에서 옵션이 지워져도 가입 상품과 만기 알림은 남아야 하므로 SET NULL이다.
ALTER TABLE subscription_registration
    ADD COLUMN product_property_id BIGINT REFERENCES product_properties(id) ON DELETE SET NULL;

-- 같은 상품은 한 번만 등록할 수 있다.
ALTER TABLE subscription_registration
    ADD CONSTRAINT uq_subscription_registration_user_product UNIQUE (user_id, product_id);
