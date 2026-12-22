package vn.company.sso.worker.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "sso.worker")
public class WorkerProperties {

    private final Probe probe = new Probe();
    private final Outbox outbox = new Outbox();
    private final Rabbit rabbit = new Rabbit();

    public Probe getProbe() {
        return probe;
    }

    public Outbox getOutbox() {
        return outbox;
    }

    public Rabbit getRabbit() {
        return rabbit;
    }

    public static class Probe {
        private boolean enabled = true;
        private long fixedDelayMs = 10_000L;
        private long initialDelayMs = 5_000L;
        private int batchSize = 20;
        private int connectTimeoutMs = 5_000;
        private int readTimeoutMs = 5_000;
        private int maxAttempts = 3;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public long getFixedDelayMs() {
            return fixedDelayMs;
        }

        public void setFixedDelayMs(long fixedDelayMs) {
            this.fixedDelayMs = fixedDelayMs;
        }

        public long getInitialDelayMs() {
            return initialDelayMs;
        }

        public void setInitialDelayMs(long initialDelayMs) {
            this.initialDelayMs = initialDelayMs;
        }

        public int getBatchSize() {
            return batchSize;
        }

        public void setBatchSize(int batchSize) {
            this.batchSize = batchSize;
        }

        public int getConnectTimeoutMs() {
            return connectTimeoutMs;
        }

        public void setConnectTimeoutMs(int connectTimeoutMs) {
            this.connectTimeoutMs = connectTimeoutMs;
        }

        public int getReadTimeoutMs() {
            return readTimeoutMs;
        }

        public void setReadTimeoutMs(int readTimeoutMs) {
            this.readTimeoutMs = readTimeoutMs;
        }

        public int getMaxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
        }
    }

    public static class Outbox {
        private boolean enabled = true;
        private long fixedDelayMs = 3_000L;
        private long initialDelayMs = 3_000L;
        private int batchSize = 50;
        private int maxAttempts = 5;
        private long baseBackoffSeconds = 10L;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public long getFixedDelayMs() {
            return fixedDelayMs;
        }

        public void setFixedDelayMs(long fixedDelayMs) {
            this.fixedDelayMs = fixedDelayMs;
        }

        public long getInitialDelayMs() {
            return initialDelayMs;
        }

        public void setInitialDelayMs(long initialDelayMs) {
            this.initialDelayMs = initialDelayMs;
        }

        public int getBatchSize() {
            return batchSize;
        }

        public void setBatchSize(int batchSize) {
            this.batchSize = batchSize;
        }

        public int getMaxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
        }

        public long getBaseBackoffSeconds() {
            return baseBackoffSeconds;
        }

        public void setBaseBackoffSeconds(long baseBackoffSeconds) {
            this.baseBackoffSeconds = baseBackoffSeconds;
        }
    }

    public static class Rabbit {
        private String exchange = "sso.lifecycle.exchange";
        private String dlx = "sso.lifecycle.dlx";
        private String dlq = "sso.lifecycle.dlq";
        private String ackQueue = "sso.ack.queue";

        public String getExchange() {
            return exchange;
        }

        public void setExchange(String exchange) {
            this.exchange = exchange;
        }

        public String getDlx() {
            return dlx;
        }

        public void setDlx(String dlx) {
            this.dlx = dlx;
        }

        public String getDlq() {
            return dlq;
        }

        public void setDlq(String dlq) {
            this.dlq = dlq;
        }

        public String getAckQueue() {
            return ackQueue;
        }

        public void setAckQueue(String ackQueue) {
            this.ackQueue = ackQueue;
        }
    }
}
