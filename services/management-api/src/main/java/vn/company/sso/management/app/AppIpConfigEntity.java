package vn.company.sso.management.app;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "app_ip_configs")
public class AppIpConfigEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "application_id", nullable = false, updatable = false)
    private UUID applicationId;

    @Column(name = "config_version", nullable = false)
    private int configVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private IpConfigStatus status;

    @Column(name = "service_cidrs", nullable = false, columnDefinition = "TEXT")
    private String serviceCidrs;

    @Column(name = "egress_cidrs", columnDefinition = "TEXT")
    private String egressCidrs;

    @Column(name = "port", nullable = false)
    private int port;

    @Column(name = "health_path", length = 255)
    private String healthPath;

    @Column(name = "shared_vip_approved", nullable = false)
    private boolean sharedVipApproved;

    @Enumerated(EnumType.STRING)
    @Column(name = "probe_status", nullable = false, length = 32)
    private ProbeStatus probeStatus;

    @Column(name = "probe_attempts", nullable = false)
    private int probeAttempts;

    @Column(name = "probe_last_error", columnDefinition = "TEXT")
    private String probeLastError;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AppIpConfigEntity() {
    }

    public AppIpConfigEntity(
            UUID id,
            UUID applicationId,
            int configVersion,
            IpConfigStatus status,
            String serviceCidrs,
            String egressCidrs,
            int port,
            String healthPath,
            boolean sharedVipApproved,
            ProbeStatus probeStatus,
            int probeAttempts,
            String probeLastError,
            Instant createdAt,
            Instant updatedAt
    ) {
        this.id = id;
        this.applicationId = applicationId;
        this.configVersion = configVersion;
        this.status = status;
        this.serviceCidrs = serviceCidrs;
        this.egressCidrs = egressCidrs;
        this.port = port;
        this.healthPath = healthPath;
        this.sharedVipApproved = sharedVipApproved;
        this.probeStatus = probeStatus;
        this.probeAttempts = probeAttempts;
        this.probeLastError = probeLastError;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getApplicationId() {
        return applicationId;
    }

    public int getConfigVersion() {
        return configVersion;
    }

    public IpConfigStatus getStatus() {
        return status;
    }

    public void setStatus(IpConfigStatus status) {
        this.status = status;
    }

    public String getServiceCidrs() {
        return serviceCidrs;
    }

    public String getEgressCidrs() {
        return egressCidrs;
    }

    public int getPort() {
        return port;
    }

    public String getHealthPath() {
        return healthPath;
    }

    public boolean isSharedVipApproved() {
        return sharedVipApproved;
    }

    public ProbeStatus getProbeStatus() {
        return probeStatus;
    }

    public void setProbeStatus(ProbeStatus probeStatus) {
        this.probeStatus = probeStatus;
    }

    public int getProbeAttempts() {
        return probeAttempts;
    }

    public void setProbeAttempts(int probeAttempts) {
        this.probeAttempts = probeAttempts;
    }

    public String getProbeLastError() {
        return probeLastError;
    }

    public void setProbeLastError(String probeLastError) {
        this.probeLastError = probeLastError;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
