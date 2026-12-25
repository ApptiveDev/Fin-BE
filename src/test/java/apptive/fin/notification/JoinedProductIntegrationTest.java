package apptive.fin.notification;

import apptive.fin.auth.security.AuthUserDetails;
import apptive.fin.notification.adapter.EmailSendPort;
import apptive.fin.notification.dto.EmailSendRequest;
import apptive.fin.notification.dto.EmailSendResult;
import apptive.fin.notification.scheduler.NotificationScheduler;
import apptive.fin.notification.service.UnsubscribeService;
import apptive.fin.support.IntegrationTestSupport;
import apptive.fin.user.UserRole;
import apptive.fin.user.entity.User;
import apptive.fin.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.net.URI;
import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 가입 상품 등록부터 만기·마감·시작 알림 메일이 실제로 만들어져 발송 포트에 넘어가는 데까지 확인한다. */
@Sql(scripts = "/sql/search-products.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(scripts = "/sql/cleanup-product-fixtures.sql", executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
class JoinedProductIntegrationTest extends IntegrationTestSupport {

    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Seoul"));

    @Autowired private WebApplicationContext applicationContext;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private UserRepository userRepository;
    @Autowired private NotificationScheduler scheduler;
    @Autowired private UnsubscribeService unsubscribeService;
    @MockitoBean private EmailSendPort emailSendPort;

    private MockMvc mockMvc;
    private Long userId;
    private Long otherUserId;
    private Long propertyId;
    private Long productId;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(applicationContext).apply(springSecurity()).build();
        given(emailSendPort.send(any())).willReturn(new EmailSendResult(true, "message-id", null));
        userId = saveUser("joined-1");
        otherUserId = saveUser("joined-2");
        productId = jdbcTemplate.queryForObject(
                "SELECT id FROM product WHERE product_code = 'SEARCH_YOUTH_SAVING'", Long.class);
        propertyId = jdbcTemplate.queryForObject(
                "SELECT id FROM product_properties WHERE product_id = ?", Long.class, productId);
        jdbcTemplate.update("INSERT INTO my_fin (user_id, product_property_id, created_at) VALUES (?, ?, now())",
                userId, propertyId);
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM users WHERE id IN (?, ?)", userId, otherUserId);
        jdbcTemplate.update("DELETE FROM notification_global WHERE email LIKE 'joined-%'");
    }

    @Test
    void 등록하면_만기일을_계산하고_만기_알림을_설정한다() throws Exception {
        LocalDate maturity = TODAY.plusMonths(12);
        register(TODAY, 12)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.productId").value(productId))
                .andExpect(jsonPath("$.productPropertyId").value(propertyId))
                .andExpect(jsonPath("$.productName").value("청년우대적금"))
                .andExpect(jsonPath("$.providerName").value("국민은행"))
                .andExpect(jsonPath("$.maturityDate").value(maturity.toString()))
                .andExpect(jsonPath("$.matured").value(false))
                .andExpect(jsonPath("$.notification.status").value("ACTIVE"))
                .andExpect(jsonPath("$.notification.schedules[*].sendDate").value(
                        contains(maturity.minusDays(30).toString(), maturity.minusDays(7).toString())));

        perform(get("/favorites"))
                .andExpect(jsonPath("$.items[0].joinedProduct.maturityDate").value(maturity.toString()));

        // 찜을 해제해도 가입 상품과 알림은 남는다
        perform(delete("/favorites/" + propertyId)).andExpect(status().isNoContent());
        perform(get("/joined-products"))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].notification.schedules", hasSize(2)));
    }

    @Test
    void 같은_상품은_한_번만_찜한_상품만_등록할_수_있다() throws Exception {
        register(TODAY, 12).andExpect(status().isCreated());
        register(TODAY, 6).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("N015"));

        mockMvc.perform(post("/joined-products").with(principal(otherUserId))
                        .contentType(MediaType.APPLICATION_JSON).content(createBody(TODAY, 12)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("N016"));
    }

    @Test
    void 가입일과_기간을_검증한다() throws Exception {
        register(TODAY.plusDays(1), 12).andExpect(jsonPath("$.code").value("N017"));
        register(TODAY.minusYears(5).minusDays(1), 12).andExpect(jsonPath("$.code").value("N017"));
        register(TODAY, 5).andExpect(jsonPath("$.code").value("N018"));
        register(TODAY.minusYears(5), 36).andExpect(status().isCreated());
    }

    @Test
    void 만기가_지난_상품은_알림_없이_등록되고_다시_등록하면_알림이_생긴다() throws Exception {
        register(TODAY.minusMonths(13), 12)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.matured").value(true))
                .andExpect(jsonPath("$.notification").value(nullValue()));

        update(TODAY, 24).andExpect(status().isOk())
                .andExpect(jsonPath("$.matured").value(false))
                .andExpect(jsonPath("$.notification.schedules", hasSize(2)));
    }

    @Test
    void 수정하면_발송_일정을_다시_잡고_꺼_둔_상태는_유지한다() throws Exception {
        register(TODAY, 12);
        Long settingId = jdbcTemplate.queryForObject(
                "SELECT id FROM notification_setting WHERE user_id = ?", Long.class, userId);
        perform(patch("/notifications/settings/" + settingId + "/toggle")).andExpect(status().isOk());

        // 만기를 23일 당기면 새 D-7 발송일이 이전 D-30 발송일과 같아진다(유니크 제약 충돌 확인)
        LocalDate startDate = TODAY.plusMonths(12).minusDays(23).minusMonths(12);
        update(startDate, 12).andExpect(status().isOk())
                .andExpect(jsonPath("$.notification.status").value("INACTIVE"))
                .andExpect(jsonPath("$.notification.schedules[*].sendDate").value(contains(
                        startDate.plusMonths(12).minusDays(30).toString(),
                        startDate.plusMonths(12).minusDays(7).toString())));
        assertThat(count("notification_schedule WHERE setting_id = " + settingId)).isEqualTo(2);
    }

    @Test
    void 유저가_지운_알림은_수정해도_되살리지_않고_직접_다시_켤_수_있다() throws Exception {
        register(TODAY, 12);
        Long settingId = jdbcTemplate.queryForObject(
                "SELECT id FROM notification_setting WHERE user_id = ?", Long.class, userId);
        perform(delete("/notifications/settings/" + settingId)).andExpect(status().isNoContent());

        update(TODAY, 24).andExpect(jsonPath("$.notification").value(nullValue()));

        createSetting(registrationId(), "SUBSCRIPTION", "MATURITY", null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.schedules", hasSize(2)));
    }

    @Test
    void 삭제하면_알림도_지워지고_남의_상품은_건드릴_수_없다() throws Exception {
        register(TODAY, 12);
        Long id = registrationId();
        mockMvc.perform(delete("/joined-products/" + id).with(principal(otherUserId)))
                .andExpect(status().isNotFound());

        perform(delete("/joined-products/" + id)).andExpect(status().isNoContent());

        perform(get("/joined-products")).andExpect(jsonPath("$", empty()));
        assertThat(count("notification_setting WHERE user_id = " + userId)).isZero();
    }

    @Test
    void 만기_알림_메일이_발송된다() throws Exception {
        register(TODAY.minusMonths(1), 12);
        // 오늘이 만기 7일 전이 되도록 맞춘다
        LocalDate maturity = TODAY.plusDays(7);
        jdbcTemplate.update("UPDATE subscription_registration SET maturity_date = ? WHERE user_id = ?",
                Date.valueOf(maturity), userId);
        sendToday("D-7");

        EmailSendRequest mail = sentMail();
        assertThat(mail.subject()).isEqualTo("[Y-Fin] 청년우대적금 만기가 일주일 남았어요");
        assertThat(mail.toString())
                .contains(maturity.getYear() + "년 " + maturity.getMonthValue() + "월 " + maturity.getDayOfMonth() + "일")
                .contains("12개월", "/recommend", "/mypage");
        assertThat(count("notification_schedule WHERE offset_label = 'D-7' AND status = 'SENT'")).isEqualTo(1);
    }

    @Test
    void 이메일을_인증하지_않으면_발송하지_않는다() throws Exception {
        jdbcTemplate.update("UPDATE users SET email_verified = FALSE WHERE id = ?", userId);
        register(TODAY.minusMonths(1), 12);
        sendToday("D-7");

        verify(emailSendPort, never()).send(any());
    }

    @Test
    void 마감_알림_메일이_7일_3일_1일_전_모두_발송된다() throws Exception {
        for (int dday : List.of(7, 3, 1)) {
            LocalDate end = TODAY.plusDays(20);
            saveRound(TODAY.minusDays(3), end);
            createSetting(productId, "ROUND", "DEADLINE", end).andExpect(status().isCreated());

            jdbcTemplate.update("UPDATE policy_product_round SET apply_end_date = ? WHERE product_id = ?",
                    Date.valueOf(TODAY.plusDays(dday)), productId);
            sendToday("D-" + dday);
            assertThat(count("notification_schedule WHERE offset_label = 'D-" + dday + "' AND status = 'SENT'"))
                    .as("D-%d", dday).isEqualTo(1);
            jdbcTemplate.update("DELETE FROM notification_setting WHERE user_id = ?", userId);
        }
    }

    @Test
    void 시작_알림_메일이_전날과_당일_모두_발송된다() throws Exception {
        for (int dday : List.of(1, 0)) {
            LocalDate start = TODAY.plusDays(10);
            saveRound(start, TODAY.plusDays(30));
            createStartSetting(start)
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.notificationType").value("START"))
                    .andExpect(jsonPath("$.schedules[*].sendDate").value(
                            contains(start.minusDays(1).toString(), start.toString())));

            jdbcTemplate.update("UPDATE policy_product_round SET apply_start_date = ? WHERE product_id = ?",
                    Date.valueOf(TODAY.plusDays(dday)), productId);
            sendToday("D-" + dday);
            assertThat(count("notification_schedule WHERE offset_label = 'D-" + dday + "' AND status = 'SENT'"))
                    .as("D-%d", dday).isEqualTo(1);
            jdbcTemplate.update("DELETE FROM notification_setting WHERE user_id = ?", userId);
        }

        ArgumentCaptor<EmailSendRequest> mails = ArgumentCaptor.forClass(EmailSendRequest.class);
        verify(emailSendPort, times(2)).send(mails.capture());
        assertThat(mails.getAllValues()).extracting(EmailSendRequest::subject).containsExactly(
                "[Y-Fin] 내일 청년우대적금 신청이 시작돼요",
                "[Y-Fin] 청년우대적금 신청이 오늘 시작됐어요");
    }

    @Test
    void 시작_알림_시점이_모두_지났으면_마감_알림으로_설정한다() throws Exception {
        LocalDate start = TODAY.minusDays(1);
        LocalDate end = TODAY.plusDays(20);
        saveRound(start, end);

        createStartSetting(start)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.notificationType").value("DEADLINE"))
                .andExpect(jsonPath("$.schedules[*].sendDate").value(contains(
                        end.minusDays(7).toString(), end.minusDays(3).toString(), end.minusDays(1).toString())));
        // 이미 마감 알림을 받고 있으면 중복이다
        createStartSetting(start).andExpect(jsonPath("$.code").value("N009"));
    }

    @Test
    void 보낼_수_없는_알림은_설정을_거부한다() throws Exception {
        createSetting(productId, "SUBSCRIPTION", "START", null).andExpect(jsonPath("$.code").value("N013"));
        createStartSetting(null).andExpect(jsonPath("$.code").value("N019"));
        createStartSetting(TODAY.plusDays(10)).andExpect(jsonPath("$.code").value("N011"));
        createSetting(productId, "ROUND", "DEADLINE", TODAY.plusDays(10)).andExpect(jsonPath("$.code").value("N011"));

        register(TODAY.minusMonths(13), 12);
        createSetting(registrationId(), "SUBSCRIPTION", "MATURITY", null).andExpect(jsonPath("$.code").value("N012"));
    }

    @Test
    void 같은_날_알림이_여러_건이면_한_통으로_묶어_보낸다() throws Exception {
        LocalDate end = TODAY.plusDays(20);
        saveRound(TODAY.minusDays(3), end);
        createSetting(productId, "ROUND", "DEADLINE", end).andExpect(status().isCreated());
        register(TODAY.minusMonths(1), 12);
        jdbcTemplate.update("UPDATE policy_product_round SET apply_end_date = ? WHERE product_id = ?",
                Date.valueOf(TODAY.plusDays(7)), productId);
        jdbcTemplate.update("UPDATE subscription_registration SET maturity_date = ? WHERE user_id = ?",
                Date.valueOf(TODAY.plusDays(7)), userId);

        sendToday("D-7");

        EmailSendRequest mail = sentMail();
        assertThat(mail.subject()).isEqualTo("[Y-Fin] 오늘 확인할 일정 2건");
        assertThat(mail.htmlBody()).containsSubsequence("마감 D-7", "만기 D-7", "선택지 비교")
                .doesNotContain("온통청년", "외 0건");
        assertThat(mail.unsubscribeUrl()).contains("/notifications/unsubscribe?email=");
        assertThat(count("notification_schedule WHERE offset_label = 'D-7' AND status = 'SENT'")).isEqualTo(2);
        assertThat(count("email_send_log WHERE user_id = " + userId
                + " AND mail_type = 'DIGEST' AND digest_key IS NOT NULL")).isEqualTo(2);
    }

    @Test
    void 끝난_알림은_목록에서_빠지고_다음_회차를_다시_설정할_수_있다() throws Exception {
        LocalDate end = TODAY.plusDays(20);
        saveRound(TODAY.minusDays(3), end);
        createSetting(productId, "ROUND", "DEADLINE", end).andExpect(status().isCreated());
        createSetting(productId, "ROUND", "DEADLINE", end).andExpect(jsonPath("$.code").value("N009"));
        perform(get("/notifications/settings")).andExpect(jsonPath("$", hasSize(1)));

        jdbcTemplate.update("UPDATE notification_schedule SET status = 'SENT'");

        perform(get("/notifications/settings")).andExpect(jsonPath("$", empty()));
        LocalDate nextEnd = TODAY.plusDays(60);
        saveRound(TODAY.plusDays(40), nextEnd);
        createSetting(productId, "ROUND", "DEADLINE", nextEnd).andExpect(status().isCreated());
        assertThat(count("notification_setting WHERE user_id = " + userId)).isEqualTo(1);
    }

    @Test
    void 받는_중인_알림은_30건까지만_설정할_수_있고_가입_상품_등록은_막지_않는다() throws Exception {
        for (int i = 0; i < 30; i++) {
            Long settingId = jdbcTemplate.queryForObject("""
                    INSERT INTO notification_setting (user_id, target_id, target_type, notification_type, status)
                    VALUES (?, ?, 'ROUND', 'DEADLINE', 'ACTIVE') RETURNING id""", Long.class, userId, -1 - i);
            jdbcTemplate.update("""
                    INSERT INTO notification_schedule (setting_id, send_date, offset_label, status)
                    VALUES (?, ?, 'D-1', 'SCHEDULED')""", settingId, Date.valueOf(TODAY.plusDays(5)));
        }
        LocalDate end = TODAY.plusDays(20);
        saveRound(TODAY.minusDays(3), end);

        createSetting(productId, "ROUND", "DEADLINE", end).andExpect(jsonPath("$.code").value("N022"));
        register(TODAY, 12).andExpect(status().isCreated())
                .andExpect(jsonPath("$.notification.schedules", hasSize(2)));

        // 하나를 꺼서 31건 → 30건이 돼도 아직 한도다. 끈 알림을 다시 켜는 것도 막는다.
        Long id = jdbcTemplate.queryForObject(
                "SELECT min(id) FROM notification_setting WHERE user_id = ?", Long.class, userId);
        perform(patch("/notifications/settings/" + id + "/toggle")).andExpect(status().isOk());
        perform(patch("/notifications/settings/" + id + "/toggle")).andExpect(jsonPath("$.code").value("N022"));
    }

    @Test
    void 전체_알림을_끄면_보내지_않고_설정은_남으며_다시_켤_수_있다() throws Exception {
        register(TODAY.minusMonths(1), 12);
        perform(get("/notifications/global")).andExpect(jsonPath("$.enabled").value(true));
        setGlobal(false).andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.pausedReason").value("MYPAGE"));

        sendToday("D-7");

        verify(emailSendPort, never()).send(any());
        perform(get("/joined-products")).andExpect(jsonPath("$[0].notification.status").value("ACTIVE"));
        setGlobal(true).andExpect(jsonPath("$.enabled").value(true));

        jdbcTemplate.update("UPDATE users SET email_verified = FALSE WHERE id = ?", userId);
        setGlobal(false).andExpect(jsonPath("$.code").value("N023"));
        mockMvc.perform(get("/notifications/global")).andExpect(status().isUnauthorized());
    }

    @Test
    void 메일_앱_원클릭_수신거부는_로그인_없이_전체_알림을_끈다() throws Exception {
        URI url = URI.create(unsubscribeService.generateUnsubscribeUrl("joined-1@example.com"));

        mockMvc.perform(post(url).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .content("List-Unsubscribe=One-Click")).andExpect(status().isOk());

        perform(get("/notifications/global")).andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.pausedReason").value("UNSUBSCRIBE"));
    }

    @Test
    void 예치_금액을_저장하고_수정할_때_보내지_않으면_유지한다() throws Exception {
        String body = createBody(TODAY, 12).replace("}", ", \"depositAmount\": %s}");
        postJoined(body.formatted("0")).andExpect(status().isBadRequest());
        postJoined(body.formatted("300000")).andExpect(jsonPath("$.depositAmount").value(300000));

        update(TODAY, 24).andExpect(jsonPath("$.depositAmount").value(300000));
    }

    @Test
    void 내_정보에_이메일_인증_여부가_있다() throws Exception {
        perform(get("/user/me")).andExpect(jsonPath("$.emailVerified").value(true));
    }

    private Long saveUser(String providerId) {
        User user = User.builder().name("유저").email(providerId + "@example.com")
                .provider("google").providerId(providerId).userRole(UserRole.RECOMMENDATION).build();
        user.verifyEmail();
        return userRepository.save(user).getId();
    }

    private ResultActions register(LocalDate startDate, int termMonths) throws Exception {
        return perform(post("/joined-products").contentType(MediaType.APPLICATION_JSON)
                .content(createBody(startDate, termMonths)));
    }

    private ResultActions postJoined(String body) throws Exception {
        return perform(post("/joined-products").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions setGlobal(boolean enabled) throws Exception {
        return perform(put("/notifications/global").contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\": " + enabled + "}"));
    }

    private String createBody(LocalDate startDate, int termMonths) {
        return """
                {"productPropertyId": %d, "startDate": "%s", "termMonths": %d}
                """.formatted(propertyId, startDate, termMonths);
    }

    private ResultActions update(LocalDate startDate, int termMonths) throws Exception {
        return perform(put("/joined-products/" + registrationId()).contentType(MediaType.APPLICATION_JSON).content("""
                {"startDate": "%s", "termMonths": %d}
                """.formatted(startDate, termMonths)));
    }

    private ResultActions createSetting(Long targetId, String targetType, String type, LocalDate deadline) throws Exception {
        return perform(post("/notifications/settings").contentType(MediaType.APPLICATION_JSON).content("""
                {"targetId": %d, "targetType": "%s", "notificationType": "%s", "deadlineDate": %s}
                """.formatted(targetId, targetType, type, deadline == null ? "null" : "\"" + deadline + "\"")));
    }

    private ResultActions createStartSetting(LocalDate startDate) throws Exception {
        return perform(post("/notifications/settings").contentType(MediaType.APPLICATION_JSON).content("""
                {"targetId": %d, "targetType": "ROUND", "notificationType": "START", "startDate": %s}
                """.formatted(productId, startDate == null ? "null" : "\"" + startDate + "\"")));
    }

    private void saveRound(LocalDate start, LocalDate end) {
        jdbcTemplate.update("DELETE FROM policy_product_round WHERE product_id = ?", productId);
        jdbcTemplate.update("""
                INSERT INTO policy_product_round (product_id, round_no, apply_start_date, apply_end_date, created_at)
                VALUES (?, 1, ?, ?, now())
                """, productId, Date.valueOf(start), Date.valueOf(end));
    }

    private void sendToday(String offsetLabel) {
        jdbcTemplate.update("""
                UPDATE notification_schedule SET send_date = ? WHERE offset_label = ?
                AND setting_id IN (SELECT id FROM notification_setting WHERE user_id = ?)
                """, Date.valueOf(TODAY), offsetLabel, userId);
        scheduler.sendScheduledNotifications();
    }

    private EmailSendRequest sentMail() {
        ArgumentCaptor<EmailSendRequest> captor = ArgumentCaptor.forClass(EmailSendRequest.class);
        verify(emailSendPort).send(captor.capture());
        return captor.getValue();
    }

    private Long registrationId() {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM subscription_registration WHERE user_id = ?", Long.class, userId);
    }

    private int count(String fromWhere) {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM " + fromWhere, Integer.class);
    }

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.with(principal(userId)));
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor principal(Long id) {
        return user(new AuthUserDetails(id, UserRole.RECOMMENDATION));
    }
}
