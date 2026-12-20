package com.zhishiku.kb.app.config;

import com.zhishiku.kb.app.service.impl.answercard.AnswerCardImpactAnalysisService;
import com.zhishiku.kb.app.service.impl.answercard.AnswerCardImpactNotificationService;
import java.lang.reflect.Constructor;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.type.AnnotationMetadata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** 只求值 Spring 条件并直接调用调度壳，不创建应用上下文或后台线程。 */
class AnswerCardImpactSchedulingTest {
    @Test
    void totalImpactSwitchControlsAnalysisRegistrationIndependentlyOfSubscriptionSwitch() {
        for (boolean enabled : new boolean[]{true, false}) {
            var context = context(Map.of(
                    "kb.answer-card.impact.enabled", enabled,
                    "kb.notification.derivation-enabled", true,
                    "kb.knowledge-subscriptions.derivation-enabled", false));
            assertThat(matches(context, AnswerCardImpactScheduler.class)).isEqualTo(enabled);
            assertThat(matches(context, AnswerCardImpactNotificationScheduler.class)).isTrue();
        }
        assertThat(matches(context(Map.of()), AnswerCardImpactScheduler.class)).isTrue();
        assertThat(matches(context(Map.of()), AnswerCardImpactNotificationScheduler.class)).isTrue();
    }

    @Test
    void globalNotificationSwitchRemovesOnlyTheNotificationScheduler() {
        for (boolean enabled : new boolean[]{true, false}) {
            var context = context(Map.of(
                    "kb.answer-card.impact.enabled", true,
                    "kb.notification.derivation-enabled", enabled,
                    "kb.knowledge-subscriptions.derivation-enabled", false));
            assertThat(matches(context, AnswerCardImpactScheduler.class)).isTrue();
            assertThat(matches(context, AnswerCardImpactNotificationScheduler.class)).isEqualTo(enabled);
        }
    }

    @Test
    void pausedNotificationPropertyLeavesTheQueueUntouchedAndOtherAnalysisStagesCanResume() {
        var properties = new AnswerCardImpactProperties();
        var notifications = mock(AnswerCardImpactNotificationService.class);
        properties.setEnabled(false);
        new AnswerCardImpactNotificationScheduler(notifications, properties).run();
        verify(notifications, never()).runOnce();

        properties.setEnabled(true);
        new AnswerCardImpactNotificationScheduler(notifications, properties).run();
        verify(notifications).runOnce();

        var analysis = mock(AnswerCardImpactAnalysisService.class);
        properties.setInitializationEnabled(false);
        properties.setQualificationEnabled(false);
        properties.setAnalysisEnabled(true);
        new AnswerCardImpactScheduler(analysis, properties).run();
        verify(analysis).runOnce();

        properties.setAnalysisEnabled(false);
        properties.setInitializationEnabled(true);
        properties.setQualificationEnabled(true);
        new AnswerCardImpactScheduler(analysis, properties).run();
        verify(analysis, org.mockito.Mockito.times(2)).runOnce();
    }

    private static ConditionContext context(Map<String, Object> properties) {
        var context = mock(ConditionContext.class);
        var environment = new StandardEnvironment();
        if (!properties.isEmpty()) {
            environment.getPropertySources().addFirst(new MapPropertySource("test", properties));
        }
        org.mockito.Mockito.when(context.getEnvironment()).thenReturn(environment);
        return context;
    }

    private static boolean matches(ConditionContext context, Class<?> component) {
        var conditionClass = ConditionalOnProperty.class.getAnnotation(
                org.springframework.context.annotation.Conditional.class).value()[0];
        try {
            Constructor<?> constructor = conditionClass.getDeclaredConstructor();
            constructor.setAccessible(true);
            var condition = (Condition) constructor.newInstance();
            var metadata = AnnotationMetadata.introspect(component);
            return condition.matches(context, metadata);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("无法评估影响调度条件", failure);
        }
    }
}
