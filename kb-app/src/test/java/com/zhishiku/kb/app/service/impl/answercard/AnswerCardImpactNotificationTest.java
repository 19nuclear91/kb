package com.zhishiku.kb.app.service.impl.answercard;

import com.zhishiku.kb.app.config.AnswerCardImpactProperties;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardImpactWork;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;

class AnswerCardImpactNotificationTest {
    @Test
    void dispatchesOnlyClaimedBoundedDeliveryWork() {
        var properties = new AnswerCardImpactProperties();
        var transactions = mock(AnswerCardImpactDeliveryTransaction.class);
        var deliveryId = UUID.fromString("6f2dfc1b-6c0d-4bf8-9a04-6d001da7d7a4");
        when(transactions.claim(org.mockito.ArgumentMatchers.anyString())).thenReturn(
                List.of(new AnswerCardImpactWork.DeliveryClaim(deliveryId, 4, 0, false)));
        var service = new AnswerCardImpactNotificationService(transactions, properties);

        assertThat(service.runOnce()).isEqualTo(1);

        verify(transactions).dispatch(deliveryId, service.owner(), 4);
    }

    @Test
    void disabledNotificationDerivationLeavesDeliveryQueueUntouched() {
        var properties = new AnswerCardImpactProperties();
        properties.setNotificationsEnabled(false);
        var transactions = mock(AnswerCardImpactDeliveryTransaction.class);
        var service = new AnswerCardImpactNotificationService(transactions, properties);

        assertThat(service.runOnce()).isZero();

        verify(transactions, never()).claim(org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void failedDeliveryIsReturnedToItsClaimWithBoundedBackoff() {
        var properties = new AnswerCardImpactProperties();
        var transactions = mock(AnswerCardImpactDeliveryTransaction.class);
        var deliveryId = UUID.fromString("9ab2e1c0-4fc9-4b28-8b7f-1782f4982bb1");
        when(transactions.claim(org.mockito.ArgumentMatchers.anyString())).thenReturn(
                List.of(new AnswerCardImpactWork.DeliveryClaim(deliveryId, 9, 2, true)));
        var service = new AnswerCardImpactNotificationService(transactions, properties);
        doThrow(new IllegalStateException("database unavailable"))
                .when(transactions).dispatch(deliveryId, service.owner(), 9);

        assertThat(service.runOnce()).isEqualTo(1);

        verify(transactions).postpone(deliveryId, service.owner(), 9, 120);
    }
}
