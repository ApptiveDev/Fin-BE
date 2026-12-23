package apptive.fin.notification.dto;

import apptive.fin.notification.entity.PausedReason;

/** @param pausedReason 꺼진 이유(MYPAGE, UNSUBSCRIBE, SPAM_COMPLAINT). 켜져 있으면 null */
public record NotificationGlobalResponse(boolean enabled, PausedReason pausedReason) {}
