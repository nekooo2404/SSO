package vn.company.sso.crm.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.listener.MessageListenerContainer;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.stereotype.Service;

import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class CrmOfflineSimulator {

    private static final Logger log = LoggerFactory.getLogger(CrmOfflineSimulator.class);
    public static final String LIFECYCLE_LISTENER_ID = "crmLifecycleListener";

    private final RabbitListenerEndpointRegistry listenerRegistry;
    private final AtomicBoolean offline = new AtomicBoolean(false);

    public CrmOfflineSimulator(RabbitListenerEndpointRegistry listenerRegistry) {
        this.listenerRegistry = listenerRegistry;
    }

    public boolean isOffline() {
        return offline.get();
    }

    public boolean isListenerRunning() {
        MessageListenerContainer container = listenerRegistry.getListenerContainer(LIFECYCLE_LISTENER_ID);
        return container != null && container.isRunning();
    }

    public SimulationState setOffline(boolean targetOffline) {
        offline.set(targetOffline);
        MessageListenerContainer container = listenerRegistry.getListenerContainer(LIFECYCLE_LISTENER_ID);
        if (container != null) {
            if (targetOffline) {
                if (container.isRunning()) {
                    container.stop();
                    log.warn("Dev Offline Simulator: stopped RabbitMQ listener container '{}'", LIFECYCLE_LISTENER_ID);
                }
            } else {
                if (!container.isRunning()) {
                    container.start();
                    log.info("Dev Offline Simulator: started RabbitMQ listener container '{}'", LIFECYCLE_LISTENER_ID);
                }
            }
        }
        return new SimulationState(offline.get(), isListenerRunning());
    }

    public record SimulationState(boolean offline, boolean listenerRunning) {
    }
}
