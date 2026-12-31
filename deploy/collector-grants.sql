-- 운영 수집기(Fin-API) 계정 fin_collector에 수집기가 읽고 쓰는 테이블만 연다.
-- 테이블은 Flyway를 실행한 fin_backend가 소유하므로 fin_backend로 적용한다(여러 번 실행해도 같다).
-- dev는 백엔드와 수집기가 같은 계정이라 쓰지 않는다. Spring Batch 메타 테이블(batch_*)은 수집기가 만들어 소유한다.
-- 수집기가 쓰는 테이블이 바뀌면(Fin-API 엔티티의 @Table) 목록을 고치고 다시 적용한다. 절차는 docs/implementation/deployment.md
GRANT SELECT, INSERT, UPDATE, DELETE ON
    product,
    product_raw,
    product_source,
    provider,
    product_properties,
    product_preferential_rates,
    product_property_keyword,
    product_property_required_keyword,
    policy_product_round,
    youth_policy,
    youth_policy_round,
    llm_enrichment_cache
TO fin_collector;

-- 위 테이블의 id 시퀀스(bigserial, identity)
DO $$
DECLARE
    seq text;
BEGIN
    FOR seq IN
        SELECT pg_get_serial_sequence(format('public.%I', t), 'id')
        FROM unnest(ARRAY[
            'product', 'product_raw', 'product_source', 'provider', 'product_properties',
            'product_preferential_rates', 'product_property_keyword', 'product_property_required_keyword',
            'policy_product_round', 'youth_policy', 'youth_policy_round', 'llm_enrichment_cache'
        ]) AS t
    LOOP
        IF seq IS NOT NULL THEN
            EXECUTE format('GRANT USAGE, SELECT ON SEQUENCE %s TO fin_collector', seq);
        END IF;
    END LOOP;
END
$$;
