package dev.rafatoba.health_tracker_aws.reminder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sns.model.PublishRequest;

class SnsReminderNotifierTest {

    private static final String TOPIC_ARN = "arn:aws:sns:eu-north-1:000000000000:NotificationsTopic-test";

    private final SnsClient sns = mock(SnsClient.class);
    private final SnsReminderNotifier notifier =
            new SnsReminderNotifier(sns, TOPIC_ARN, ZoneId.of("Europe/Berlin"));

    @Test
    void publishesToTheTopicWithAnAsciiSubjectAndTheTextAndBerlinTimeInTheBody() {
        // 09:00 UTC is 10:00 in Berlin in winter (CET, UTC+1)
        Reminder reminder = new Reminder(
                "r1", "Cardiólogo", Instant.parse("2026-12-15T09:00:00Z"), ReminderStatus.SCHEDULED, null, 1);

        notifier.send(reminder);

        PublishRequest request = published();
        assertThat(request.topicArn()).isEqualTo(TOPIC_ARN);
        assertThat(request.subject())
                .isEqualTo("Health Tracker reminder")
                .doesNotContain("Cardiólogo")
                .hasSizeLessThan(100)
                .doesNotContain("\n", "\r");
        assertThat(StandardCharsets.US_ASCII.newEncoder().canEncode(request.subject())).isTrue();
        assertThat(request.message()).isEqualTo("""
                Cardiólogo
                Due: Tuesday 15 December 2026, 10:00 (Europe/Berlin)""");
    }

    @Test
    void showsSummerTimeInBerlin() {
        // 08:00 UTC is 10:00 in Berlin in summer (CEST, UTC+2)
        Reminder reminder = new Reminder(
                "r1", "Take the pill", Instant.parse("2027-07-01T08:00:00Z"), ReminderStatus.SCHEDULED, null, 1);

        notifier.send(reminder);

        assertThat(published().message()).endsWith("Due: Thursday 1 July 2027, 10:00 (Europe/Berlin)");
    }

    private PublishRequest published() {
        ArgumentCaptor<PublishRequest> request = ArgumentCaptor.forClass(PublishRequest.class);
        verify(sns).publish(request.capture());
        return request.getValue();
    }
}
