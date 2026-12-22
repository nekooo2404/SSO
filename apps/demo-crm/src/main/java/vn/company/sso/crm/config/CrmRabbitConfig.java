package vn.company.sso.crm.config;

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
public class CrmRabbitConfig {

    @Bean("crmLifecycleExchange")
    public TopicExchange crmLifecycleExchange(CrmProperties properties) {
        return ExchangeBuilder.topicExchange(properties.getSso().getLifecycleExchange())
                .durable(true)
                .build();
    }

    @Bean("crmLifecycleDlx")
    public TopicExchange crmLifecycleDlx(CrmProperties properties) {
        return ExchangeBuilder.topicExchange(properties.getSso().getLifecycleDlx())
                .durable(true)
                .build();
    }

    @Bean("crmLifecycleQueue")
    public Queue crmLifecycleQueue(CrmProperties properties) {
        return QueueBuilder.durable(properties.getSso().getLifecycleQueue())
                .deadLetterExchange(properties.getSso().getLifecycleDlx())
                .deadLetterRoutingKey("crm.dead")
                .build();
    }

    @Bean
    public Binding crmLifecycleBinding(
            @Qualifier("crmLifecycleQueue") Queue crmLifecycleQueue,
            @Qualifier("crmLifecycleExchange") TopicExchange crmLifecycleExchange,
            CrmProperties properties
    ) {
        String routingKey = properties.getSso().getTenantSlug() + ".#";
        return BindingBuilder.bind(crmLifecycleQueue)
                .to(crmLifecycleExchange)
                .with(routingKey);
    }

    @Bean
    public MessageConverter jacksonMessageConverter(ObjectMapper objectMapper) {
        return new Jackson2JsonMessageConverter(objectMapper);
    }
}
