package com.ess.modules.schedule.service;

/**
 * Publication's narrow output port. Implementations enqueue within the current
 * transaction and do not dispatch messages for a rolled-back publication.
 */
@FunctionalInterface
public interface PublicationNotificationOutbox {
    void sendPublicationNotification(Long scheduleId);
}
