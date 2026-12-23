package com.sentinelapi.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.boot.autoconfigure.amqp.RabbitTemplateConfigurer;
import org.springframework.boot.autoconfigure.amqp.SimpleRabbitListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitConfig {

    public static final String SCAN_EXCHANGE = "sentinel.scan.exchange";
    public static final String SCAN_DLX = "sentinel.scan.dlx";
    public static final String SCAN_JOBS_QUEUE = "scan_jobs";
    public static final String SCAN_JOBS_DLQ = "scan_jobs_dlq";
    public static final String SCAN_ROUTING_KEY = "scan.requested";
    public static final String SCAN_DLQ_ROUTING_KEY = "scan.dlq";

    @Bean
    public DirectExchange scanExchange() {
        return new DirectExchange(SCAN_EXCHANGE, true, false);
    }

    @Bean
    public DirectExchange scanDeadLetterExchange() {
        return new DirectExchange(SCAN_DLX, true, false);
    }

    @Bean
    public Queue scanJobsQueue() {
        return QueueBuilder.durable(SCAN_JOBS_QUEUE)
                .withArgument("x-dead-letter-exchange", SCAN_DLX)
                .withArgument("x-dead-letter-routing-key", SCAN_DLQ_ROUTING_KEY)
                .build();
    }

    @Bean
    public Queue scanJobsDlq() {
        return QueueBuilder.durable(SCAN_JOBS_DLQ).build();
    }

    @Bean
    public Binding scanJobsBinding(Queue scanJobsQueue, DirectExchange scanExchange) {
        return BindingBuilder.bind(scanJobsQueue).to(scanExchange).with(SCAN_ROUTING_KEY);
    }

    @Bean
    public Binding scanJobsDlqBinding(Queue scanJobsDlq, DirectExchange scanDeadLetterExchange) {
        return BindingBuilder.bind(scanJobsDlq).to(scanDeadLetterExchange).with(SCAN_DLQ_ROUTING_KEY);
    }

    @Bean
    public MessageConverter jacksonMessageConverter(ObjectMapper objectMapper) {
        return new Jackson2JsonMessageConverter(objectMapper);
    }

    @Bean
    public RabbitTemplate rabbitTemplate(
            RabbitTemplateConfigurer configurer,
            ConnectionFactory connectionFactory,
            MessageConverter jacksonMessageConverter) {
        RabbitTemplate template = new RabbitTemplate();
        configurer.configure(template, connectionFactory);
        template.setMessageConverter(jacksonMessageConverter);
        template.setObservationEnabled(true);
        return template;
    }

    @Bean
    public SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(
            SimpleRabbitListenerContainerFactoryConfigurer configurer,
            ConnectionFactory connectionFactory,
            MessageConverter jacksonMessageConverter) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        configurer.configure(factory, connectionFactory);
        factory.setMessageConverter(jacksonMessageConverter);
        factory.setDefaultRequeueRejected(false);
        factory.setObservationEnabled(true);
        return factory;
    }
}
