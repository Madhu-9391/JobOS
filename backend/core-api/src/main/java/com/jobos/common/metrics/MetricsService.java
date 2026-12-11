package com.jobos.common.metrics;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * Every metric here is namespaced `jobos.*` and shows up automatically at
 * /actuator/prometheus once Prometheus scrapes it (see infra/prometheus/prometheus.yml) —
 * no extra wiring needed beyond calling these methods from the services that already do the
 * real work. The Grafana dashboard (infra/grafana/dashboards/jobos-overview.json) graphs
 * exactly these metric names, so a change here should stay in sync with that dashboard.
 */
@Component
public class MetricsService {

    private final MeterRegistry registry;

    public MetricsService(MeterRegistry registry) {
        this.registry = registry;
    }

    public void recordJobIngested(String source) {
        registry.counter("jobos.jobs.ingested", "source", source).increment();
    }

    public void recordAtsScored(String priority) {
        registry.counter("jobos.ats.scored", "priority", priority).increment();
    }

    public void recordResumeTailored(boolean metAtsTarget) {
        registry.counter("jobos.resumes.tailored", "met_ats_target", String.valueOf(metAtsTarget)).increment();
    }

    public void recordApplicationCreated(String source) {
        registry.counter("jobos.applications.created", "source", source).increment();
    }

    public void recordReferralSent(String status) {
        registry.counter("jobos.referrals.sent", "status", status).increment();
    }

    public void recordBeastModeRun() {
        registry.counter("jobos.beastmode.runs").increment();
    }

    public void recordBeastModeAgentOutcome(String outcome) {
        registry.counter("jobos.beastmode.agent.tasks", "outcome", outcome).increment();
    }

    /**
     * Every AiHub call, tagged by provider and task. Deliberately the same shape a future
     * cost/usage dashboard would need (provider distribution, task distribution, success
     * rate) - built in from the AI Hub's first day rather than bolted on later.
     */
    public void recordAiCall(String provider, String task, boolean success) {
        registry.counter("jobos.ai.calls", "provider", provider, "task", task, "success", String.valueOf(success)).increment();
    }

    /** Tokens reported by a provider for one call, split prompt vs completion. */
    public void recordAiTokens(String provider, String task, long promptTokens, long completionTokens) {
        registry.counter("jobos.ai.tokens", "provider", provider, "task", task, "type", "prompt").increment(promptTokens);
        registry.counter("jobos.ai.tokens", "provider", provider, "task", task, "type", "completion").increment(completionTokens);
    }

    public io.micrometer.core.instrument.Timer.Sample startTimer() {
        return io.micrometer.core.instrument.Timer.start(registry);
    }

    public void stopTimer(io.micrometer.core.instrument.Timer.Sample sample, String metricName) {
        sample.stop(registry.timer(metricName));
    }
}
