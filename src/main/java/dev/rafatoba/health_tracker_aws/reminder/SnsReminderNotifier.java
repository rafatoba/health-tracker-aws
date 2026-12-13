package dev.rafatoba.health_tracker_aws.reminder;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sns.model.PublishRequest;

/**
 * Publishes each reminder to the SNS topic {@code NotificationsTopic}, whose email subscription delivers
 * it. The text and the due time go in the message body:
 *
 * <pre>
 * Cardiólogo
 * Due: Tuesday 15 December 2026, 10:00 (Europe/Berlin)
 * </pre>
 */
class SnsReminderNotifier implements ReminderNotifier {

    /**
     * SNS subjects must be ASCII, shorter than 100 characters and without line breaks, so the reminder text
     * (user input, maybe with accents) never goes here.
     */
    static final String SUBJECT = "Health Tracker reminder";

    private static final DateTimeFormatter DUE_FORMAT =
            DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH:mm", Locale.ENGLISH);

    private final SnsClient sns;
    private final String topicArn;
    private final ZoneId displayZone;

    /**
     * @param displayZone time zone the due time is shown in (the stored {@code dueAt} is UTC)
     */
    SnsReminderNotifier(SnsClient sns, String topicArn, ZoneId displayZone) {
        this.sns = sns;
        this.topicArn = topicArn;
        this.displayZone = displayZone;
    }

    @Override
    public void send(Reminder reminder) {
        sns.publish(PublishRequest.builder()
                .topicArn(topicArn)
                .subject(SUBJECT)
                .message(message(reminder))
                .build());
    }

    String message(Reminder reminder) {
        String due = DUE_FORMAT.format(reminder.dueAt().atZone(displayZone));
        // \n, not %n: the same body on every platform
        return "%s\nDue: %s (%s)".formatted(reminder.text(), due, displayZone.getId());
    }
}
