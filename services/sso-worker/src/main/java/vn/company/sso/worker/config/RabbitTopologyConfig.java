package vn.company.sso.worker.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitTopologyConfig {

    @Bean("lifecycleExchange")
    public TopicExchange lifecycleExchange(WorkerProperties properties) {
        return ExchangeBuilder.topicExchange(properties.getRabbit().getExchange())
                .durable(true)
                .build();
    }

    @Bean("lifecycleDlx")
    public TopicExchange lifecycleDlx(WorkerProperties properties) {
        return ExchangeBuilder.topicExchange(properties.getRabbit().getDlx())
                .durable(true)
                .build();
    }

    @Bean("ackQueue")
    public Queue ackQueue(WorkerProperties properties) {
        return QueueBuilder.durable(properties.getRabbit().getAckQueue())
                .deadLetterExchange(properties.getRabbit().getDlx())
                .deadLetterRoutingKey("ack.dead")
                .build();
    }

    @Bean("lifecycleDlq")
    public Queue lifecycleDlq(WorkerProperties properties) {
        return QueueBuilder.durable(properties.getRabbit().getDlq())
                .build();
    }

    @Bean
    public Binding lifecycleDlqBinding(
            @Qualifier("lifecycleDlq") Queue lifecycleDlq,
            @Qualifier("lifecycleDlx") TopicExchange lifecycleDlx
    ) {
        return BindingBuilder.bind(lifecycleDlq)
                .to(lifecycleDlx)
                .with("#");
    }

    @Bean
    public MessageConverter jacksonMessageConverter(ObjectMapper objectMapper) {
        return new Jackson2JsonMessageConverter(objectMapper);
    }
}
