package com.jobos.analytics.controller;
import com.jobos.analytics.dto.DashboardResponse;
import com.jobos.analytics.service.AnalyticsService;
import com.jobos.analytics.service.AnalyticsReadService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;
@RestController
@RequestMapping("/api/analytics")
public class AnalyticsController {
    @org.springframework.beans.factory.annotation.Value("${jobos.performance.coalesce-reads:false}")
    private boolean coalesceReads;
    private final com.jobos.common.performance.ReadCoalescer<UUID,DashboardResponse> dashboardReads = new com.jobos.common.performance.ReadCoalescer<>();
    private final AnalyticsService analyticsService;
    private final AnalyticsReadService readService;
    private final boolean sql;
    public AnalyticsController(AnalyticsService analyticsService, AnalyticsReadService readService,
        @Value("${jobos.analytics.sql-read.enabled:false}") boolean sql) {
        this.analyticsService=analyticsService; this.readService=readService; this.sql=sql;
    }
    @GetMapping("/dashboard")
    public ResponseEntity<DashboardResponse> dashboard(Authentication authentication) {
        UUID userId=(UUID) authentication.getPrincipal();
        var data = coalesceReads ? dashboardReads.read(userId,() -> readDashboard(userId)) : readDashboard(userId);
        return ResponseEntity.ok(data);
    }
    private DashboardResponse readDashboard(UUID userId) {
        return sql ? readService.buildDashboard(userId) : analyticsService.buildDashboard(userId);
    }
}
