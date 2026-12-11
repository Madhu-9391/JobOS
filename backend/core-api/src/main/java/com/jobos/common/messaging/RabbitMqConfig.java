package com.jobos.common.messaging;

import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.retry.RejectAndDontRequeueRecoverer;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.retry.support.RetryTemplate;

/**
 * Implements the agent-messaging contract described in the SAD §8: a single topic exchange
 * (`jobos.agents`), routing keys shaped `agent.<name>.<action>`, and a dead-letter exchange
 * for retries. This phase wires up the resume-tailoring agent as the first real example of
 * the pattern — every other agent in Module 13 (cover-letter, interview-coach, etc.) follows
 * the exact same shape: its own queue bound to the same exchange, its own @RabbitListener.
 */
@Configuration
public class RabbitMqConfig {

    public static final String AGENTS_EXCHANGE = "jobos.agents";
    public static final String DLX_EXCHANGE = "jobos.agents.dlx";

    public static final String RESUME_TAILOR_QUEUE = "jobos.agents.resume-tailor";
    public static final String RESUME_TAILOR_ROUTING_KEY = "agent.resume-tailor.tailor";
    public static final String RESUME_TAILOR_DLQ = "jobos.agents.resume-tailor.dlq";
    public static final String RESUME_TAILOR_DLQ_ROUTING_KEY = "agent.resume-tailor.tailor.dlq";

    public static final String COVER_LETTER_QUEUE = "jobos.agents.cover-letter";
    public static final String COVER_LETTER_ROUTING_KEY = "agent.cover-letter.generate";
    public static final String COVER_LETTER_DLQ = "jobos.agents.cover-letter.dlq";
    public static final String COVER_LETTER_DLQ_ROUTING_KEY = "agent.cover-letter.generate.dlq";

    public static final String INTERVIEW_COACH_QUEUE = "jobos.agents.interview-coach";
    public static final String INTERVIEW_COACH_ROUTING_KEY = "agent.interview-coach.generate";
    public static final String INTERVIEW_COACH_DLQ = "jobos.agents.interview-coach.dlq";
    public static final String INTERVIEW_COACH_DLQ_ROUTING_KEY = "agent.interview-coach.generate.dlq";

    @Bean
    public TopicExchange agentsExchange() {
        return new TopicExchange(AGENTS_EXCHANGE, true, false);
    }

    @Bean
    public TopicExchange agentsDlxExchange() {
        return new TopicExchange(DLX_EXCHANGE, true, false);
    }

    /**
     * The 3-attempt retry itself happens in-process via Spring Retry (see the
     * RetryOperationsInterceptor on the listener container factory below) — that's simpler
     * and faster than bouncing messages through a separate TTL retry queue. Once those 3
     * attempts are exhausted, RejectAndDontRequeueRecoverer causes the broker to dead-letter
     * the message straight to the final DLQ via this queue's configured DLX, where it sits
     * for manual/UI inspection (agent_tasks-style) rather than retrying forever.
     */
    @Bean
    public Queue resumeTailorQueue() {
        return QueueBuilder.durable(RESUME_TAILOR_QUEUE)
                .withArgument("x-dead-letter-exchange", DLX_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", RESUME_TAILOR_DLQ_ROUTING_KEY)
                .build();
    }

    @Bean
    public Binding resumeTailorBinding() {
        return BindingBuilder.bind(resumeTailorQueue()).to(agentsExchange()).with(RESUME_TAILOR_ROUTING_KEY);
    }

    /** Final dead-letter queue: messages that exhausted retries land here for manual/UI inspection. */
    @Bean
    public Queue resumeTailorDlq() {
        return QueueBuilder.durable(RESUME_TAILOR_DLQ).build();
    }

    @Bean
    public Binding resumeTailorDlqBinding() {
        return BindingBuilder.bind(resumeTailorDlq()).to(agentsDlxExchange())
                .with(RESUME_TAILOR_DLQ_ROUTING_KEY);
    }

    /** Second real Module 13 agent, same shape as resume-tailor: own queue, own DLX routing, own DLQ. */
    @Bean
    public Queue coverLetterQueue() {
        return QueueBuilder.durable(COVER_LETTER_QUEUE)
                .withArgument("x-dead-letter-exchange", DLX_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", COVER_LETTER_DLQ_ROUTING_KEY)
                .build();
    }

    @Bean
    public Binding coverLetterBinding() {
        return BindingBuilder.bind(coverLetterQueue()).to(agentsExchange()).with(COVER_LETTER_ROUTING_KEY);
    }

    @Bean
    public Queue coverLetterDlq() {
        return QueueBuilder.durable(COVER_LETTER_DLQ).build();
    }

    @Bean
    public Binding coverLetterDlqBinding() {
        return BindingBuilder.bind(coverLetterDlq()).to(agentsDlxExchange()).with(COVER_LETTER_DLQ_ROUTING_KEY);
    }

    /** Third real Module 13 agent, same shape again: own queue, own DLX routing, own DLQ. */
    @Bean
    public Queue interviewCoachQueue() {
        return QueueBuilder.durable(INTERVIEW_COACH_QUEUE)
                .withArgument("x-dead-letter-exchange", DLX_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", INTERVIEW_COACH_DLQ_ROUTING_KEY)
                .build();
    }

    @Bean
    public Binding interviewCoachBinding() {
        return BindingBuilder.bind(interviewCoachQueue()).to(agentsExchange()).with(INTERVIEW_COACH_ROUTING_KEY);
    }

    @Bean
    public Queue interviewCoachDlq() {
        return QueueBuilder.durable(INTERVIEW_COACH_DLQ).build();
    }

    @Bean
    public Binding interviewCoachDlqBinding() {
        return BindingBuilder.bind(interviewCoachDlq()).to(agentsDlxExchange()).with(INTERVIEW_COACH_DLQ_ROUTING_KEY);
    }

    @Bean
    public MessageConverter jsonMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }

    /**
     * Bounded retry: 3 in-process attempts (matching the SAD §8 agent contract's maxAttempts)
     * via the RetryOperationsInterceptor below, applied to every listener built from this
     * factory - both resume-tailor and cover-letter agents use it. Once those 3 attempts are
     * exhausted, RejectAndDontRequeueRecoverer causes the broker to dead-letter the message
     * straight to that queue's configured DLQ instead of retrying forever.
     */
    @Bean
    public SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(
            ConnectionFactory connectionFactory, MessageConverter messageConverter) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(messageConverter);

        RetryTemplate retryTemplate = new RetryTemplate();
        retryTemplate.setRetryPolicy(new org.springframework.retry.policy.SimpleRetryPolicy(3));
        var retryInterceptor = RetryInterceptorBuilder.stateless()
                .retryOperations(retryTemplate)
                .recoverer(new RejectAndDontRequeueRecoverer())
                .build();
        factory.setAdviceChain(retryInterceptor);

        return factory;
    }
}
