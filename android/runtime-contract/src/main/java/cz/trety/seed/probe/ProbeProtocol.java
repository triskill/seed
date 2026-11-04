package cz.trety.seed.probe;
/** Debug feasibility protocol only; not the production runtime IPC contract. */
public final class ProbeProtocol {
    private ProbeProtocol() {}
    public static final String TOKEN = "cz.trety.seed.probe.v1";
    public static final String PERMISSION = "cz.trety.seed.permission.RUNTIME_PROBE";
    public static final String TRUSTED = "cz.trety.seed";
    public static final String CANARY = "provider-isolation-canary";
}
