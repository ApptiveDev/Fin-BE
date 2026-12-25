package apptive.fin.notification.scheduler;

import apptive.fin.notification.NotificationProperties;
import apptive.fin.notification.adapter.EmailSendPort;
import apptive.fin.notification.dto.DigestEmailData;
import apptive.fin.notification.dto.DigestEmailData.DigestItem;
import apptive.fin.notification.dto.EmailSendResult;
import apptive.fin.notification.entity.MailType;
import apptive.fin.notification.scheduler.NotificationScheduleTxHelper.EmailSendContext;
import apptive.fin.notification.service.EmailTemplateService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class NotificationDigestTest {

    private final EmailTemplateService templateService = mock(EmailTemplateService.class);

    @Test
    void 마감이_가까운_순_시작_만기_순으로_10건까지만_보여준다() {
        NotificationScheduleTxHelper helper = new NotificationScheduleTxHelper(
                null, null, templateService, null, null, null, mock(NotificationProperties.class));
        List<EmailSendContext> contexts = new ArrayList<>();
        for (long id = 1; id <= 8; id++) {
            contexts.add(context(id, MailType.MATURITY, 30));
        }
        contexts.add(context(9, MailType.START, 0));
        contexts.add(context(10, MailType.DEADLINE, 7));
        contexts.add(context(11, MailType.DEADLINE, 1));

        var request = helper.buildDigest(contexts);

        ArgumentCaptor<DigestEmailData> data = ArgumentCaptor.forClass(DigestEmailData.class);
        verify(templateService).buildDigestEmailV2(data.capture());
        assertThat(data.getValue().count()).isEqualTo(11);
        assertThat(data.getValue().moreCount()).isEqualTo(1);
        assertThat(data.getValue().items()).hasSize(10).extracting(DigestItem::title)
                .startsWith("DEADLINE-1", "DEADLINE-7", "START-0", "MATURITY-30");
        assertThat(request.mailType()).isEqualTo(MailType.DIGEST);
        assertThat(request.unsubscribeUrl()).isEqualTo("https://unsub");
    }

    @Test
    void 한_알림을_준비하다_실패해도_나머지는_보내고_발송_예외는_실패로_기록한다() {
        NotificationScheduleTxHelper helper = mock(NotificationScheduleTxHelper.class);
        EmailSendPort port = mock(EmailSendPort.class);
        EmailSendContext ok = context(2, MailType.DEADLINE, 1);
        given(helper.claimSchedule(1L)).willThrow(new IllegalStateException("템플릿 오류"));
        given(helper.claimSchedule(2L)).willReturn(ok);
        given(port.send(any())).willThrow(new IllegalStateException("연결 실패"));

        new NotificationScheduleProcessor(helper, port).processUserSchedules(List.of(1L, 2L));

        verify(helper).completeSchedule(eq(ok), argThat((EmailSendResult result) -> !result.success()), eq(null));
    }

    private static EmailSendContext context(long id, MailType type, int dday) {
        return new EmailSendContext(id, "a@example.com", "제목", "본문", type, "https://unsub", dday,
                DigestItem.builder().title(type + "-" + dday).build(), null);
    }
}
