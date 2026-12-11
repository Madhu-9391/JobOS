package com.jobos.common.ai;

import java.util.List;

/**
 * The user-owned cloud models to try for one call, best first. Declared here, implemented in the
 * aiprovider module, so the hub never depends on how providers are stored or reached. Must return
 * an empty list (never throw) when the user has no usable cloud provider, has switched cloud use
 * off, or the capability is one cloud providers do not serve.
 */
public interface UserProviderChain {

    record Policy(String mode,String model) {
        public static final Policy AUTO = new Policy("AUTO",null);
        public boolean localOnly(){return "LOCAL_ONLY".equals(mode)||"PRIVACY_LOCAL".equals(mode);}
        public boolean strictCloud(){return "CLOUD_PIN".equals(mode);}
    }
    default Policy policy(AiCallContext ctx){return Policy.AUTO;}
    List<AiProvider> candidatesFor(AiCallContext ctx, AiCapability capability);
}
