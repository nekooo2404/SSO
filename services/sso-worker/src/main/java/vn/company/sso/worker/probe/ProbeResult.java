package vn.company.sso.worker.probe;

public record ProbeResult(
        boolean passed,
        String resolvedIp,
        String errorSummary
) {

    public static ProbeResult passed(String resolvedIp) {
        return new ProbeResult(true, resolvedIp, null);
    }

    public static ProbeResult failed(String errorSummary) {
        return new ProbeResult(false, null, errorSummary);
    }
}
