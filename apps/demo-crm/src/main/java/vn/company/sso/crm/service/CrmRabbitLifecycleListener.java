package vn.company.sso.crm.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;
import vn.company.sso.crm.config.CrmProperties;
import vn.company.sso.sdk.lifecycle.DeliveryAckPayload;
import vn.company.sso.sdk.lifecycle.LifecycleEventEnvelope;
import vn.company.sso.sdk.lifecycle.ProcessOutcome;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

@Component
public class CrmRabbitLifecycleListener {

    private static final Logger log = LoggerFactory.getLogger(CrmRabbitLifecycleListener.class);

    private final CrmLifecycleService lifecycleService;
    private final RabbitTemplate rabbitTemplate;
    private final CrmProperties crmProperties;
    private final ObjectMapper objectMapper;

    public CrmRabbitLifecycleListener(
            CrmLifecycleService lifecycleService,
            RabbitTemplate rabbitTemplate,
            CrmProperties crmProperties,
            ObjectMapper objectMapper
    ) {
        this.lifecycleService = lifecycleService;
        this.rabbitTemplate = rabbitTemplate;
        this.crmProperties = crmProperties;
        this.objectMapper = objectMapper;
    }

    @RabbitListener(
            id = CrmOfflineSimulator.LIFECYCLE_LISTENER_ID,
            queues = "${crm.sso.lifecycle-queue:sso.app.crm.events}"
    )
    public void onLifecycleEvent(Message message) {
        if (message == null) {
            throw new AmqpRejectAndDontRequeueException("Received null AMQP lifecycle message");
        }

        LifecycleEventEnvelope envelope = parseEnvelope(message);

        // 1. Commit local DB transaction first (idempotency + monotonic version + user update)
        ProcessOutcome outcome = lifecycleService.processEventTransactional(envelope);
        // 2. Ensure local authorization cache is invalidated strictly AFTER DB commit
        if (outcome == ProcessOutcome.PROCESSED) {
            lifecycleService.invalidateAuthorizationCache(envelope);
        }
        log.info("Processed lifecycle eventId={} type={} version={} outcome={}",
                envelope.eventId(), envelope.eventType(), envelope.eventVersion(), outcome);

        // 3. Publish DeliveryAckPayload AFTER local DB commit
        DeliveryAckPayload ackPayload = lifecycleService.buildDeliveryAck(envelope);
        rabbitTemplate.convertAndSend(crmProperties.getSso().getAckQueue(), ackPayload);
    }

    private LifecycleEventEnvelope parseEnvelope(Message message) {
        MessageProperties props = message.getMessageProperties();
        String payloadJson = message.getBody() != null
                ? new String(message.getBody(), StandardCharsets.UTF_8)
                : "{}";

        JsonNode bodyNode = tryParseJson(payloadJson);

        String eventId = firstNonBlank(
                headerAsString(props, "eventId"),
                props != null ? props.getMessageId() : null,
                bodyText(bodyNode, "eventId")
        );
        if (eventId == null) {
            throw new AmqpRejectAndDontRequeueException("Malformed lifecycle message: missing eventId");
        }

        UUID tenantId = parseUuid(firstNonBlank(
                headerAsString(props, "tenantId"),
                bodyText(bodyNode, "tenantId")
        ));
        String tenantSlug = firstNonBlank(
                headerAsString(props, "tenantSlug"),
                bodyText(bodyNode, "tenantSlug"),
                crmProperties.getSso().getTenantSlug()
        );
        String issuer = firstNonBlank(
                headerAsString(props, "issuer"),
                bodyText(bodyNode, "issuer")
        );
        String subject = firstNonBlank(
                headerAsString(props, "subject"),
                bodyText(bodyNode, "subject")
        );
        String eventType = firstNonBlank(
                headerAsString(props, "eventType"),
                bodyText(bodyNode, "eventType")
        );
        if (eventType == null) {
            throw new AmqpRejectAndDontRequeueException("Malformed lifecycle message: missing eventType");
        }
        long eventVersion = parseLong(
                headerAsObject(props, "eventVersion"),
                bodyNode != null && bodyNode.has("eventVersion") ? bodyNode.get("eventVersion").asLong(0L) : 0L
        );

        return new LifecycleEventEnvelope(
                eventId,
                tenantId,
                tenantSlug,
                issuer,
                subject,
                eventType,
                eventVersion,
                payloadJson
        );
    }

    private JsonNode tryParseJson(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(payloadJson);
        } catch (Exception ex) {
            return null;
        }
    }

    private static Object headerAsObject(MessageProperties props, String key) {
        if (props == null || props.getHeaders() == null) {
            return null;
        }
        return props.getHeaders().get(key);
    }

    private static String headerAsString(MessageProperties props, String key) {
        Object val = headerAsObject(props, key);
        if (val == null) {
            return null;
        }
        String str = val.toString().trim();
        return str.isEmpty() ? null : str;
    }

    private static String bodyText(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode child = node.path(field);
        if (child.isMissingNode() || child.isNull()) {
            return null;
        }
        String text = child.asText();
        return text == null || text.isBlank() ? null : text.trim();
    }

    private static String firstNonBlank(String... candidates) {
        for (String candidate : candidates) {
            if (candidate != null && !candidate.isBlank()) {
                return candidate.trim();
            }
        }
        return null;
    }

    private static UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static long parseLong(Object headerVal, long fallback) {
        if (headerVal instanceof Number num) {
            return num.longValue();
        }
        if (headerVal instanceof String s && !s.isBlank()) {
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }
}
