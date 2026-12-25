package apptive.fin.notification.dto;

import jakarta.validation.constraints.NotNull;

public record NotificationGlobalRequest(@NotNull Boolean enabled) {}
