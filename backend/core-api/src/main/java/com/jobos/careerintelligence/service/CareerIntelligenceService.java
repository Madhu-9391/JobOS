package com.jobos.careerintelligence.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.jobos.common.ai.AiCallContext;
import com.jobos.common.ai.AiHub;
import com.jobos.common.ai.AiTaskType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
@Slf4j
public class CareerIntelligenceService {
    private final JdbcTemplate jdbc;
    private final AiHub aiHub;

    @Transactional(readOnly = true)
    public Map<String, Object> overview(UUID userId) {
        long matches = count("SELECT count(*) FROM job_matches WHERE user_id = ?", userId);
        long applications = count("SELECT count(*) FROM applications WHERE user_id = ?", userId);
        long activeTasks = count("SELECT count(*) FROM career_agent_tasks WHERE user_id = ? AND status IN ('READY','RUNNING','IN_PROGRESS','BLOCKED')", userId);
        long memories = count("SELECT count(*) FROM career_memory WHERE user_id = ?", userId);
        long runs = count("SELECT count(*) FROM career_agent_runs WHERE user_id = ?", userId);
        List<Map<String,Object>> outcomes = new ArrayList<>(jdbc.query(
                "SELECT agent_type, outcome, count(*) AS total FROM career_outcomes WHERE user_id = ? GROUP BY agent_type, outcome ORDER BY agent_type, outcome",
                (rs, n) -> Map.of("agentType", rs.getString("agent_type"), "outcome", rs.getString("outcome"), "total", rs.getLong("total")), userId));
        outcomes.addAll(jdbc.query("SELECT stage AS outcome,count(*) AS total FROM applications WHERE user_id=? AND stage IN ('OFFER','REJECTED','GHOSTED','OA','ASSIGNMENT','HR_ROUND','TECHNICAL','MANAGER_ROUND') GROUP BY stage ORDER BY stage",
                (rs,n) -> Map.of("agentType","APPLICATION_PIPELINE","outcome",rs.getString("outcome"),"total",rs.getLong("total")), userId));
        List<Map<String,Object>> recentRuns = jdbc.query(
                "SELECT id, status, goal, summary, created_at FROM career_agent_runs WHERE user_id = ? ORDER BY created_at DESC LIMIT 8",
                (rs, n) -> Map.of("id", rs.getObject("id"), "status", rs.getString("status"), "goal", rs.getString("goal"),
                        "summary", Objects.toString(rs.getString("summary"), ""), "createdAt", rs.getTimestamp("created_at").toInstant()), userId);
        return Map.of("metrics", Map.of("jobMatches", matches, "applications", applications, "activeTasks", activeTasks,
                        "memories", memories, "plansCreated", runs),
                "outcomes", outcomes, "recentRuns", recentRuns, "agents", agentCatalog());
    }

    @Transactional
    public Map<String,Object> createPlan(UUID userId, String requestedGoal) {
        String goal = requestedGoal == null || requestedGoal.isBlank()
                ? "Improve job-search outcomes by prioritizing the highest-value next actions" : limit(requestedGoal.trim(), 300);
        long matches = count("SELECT count(*) FROM job_matches WHERE user_id = ?", userId);
        long highMatches = count("SELECT count(*) FROM job_matches WHERE user_id = ? AND ats_score >= 75 AND status IN ('NEW','BOOKMARKED')", userId);
        long applications = count("SELECT count(*) FROM applications WHERE user_id = ?", userId);
        long prepared = count("SELECT count(*) FROM applications WHERE user_id = ? AND stage = 'PREPARED'", userId);
        long interviews = count("SELECT count(*) FROM applications WHERE user_id = ? AND stage IN ('OA','ASSIGNMENT','HR_ROUND','TECHNICAL','MANAGER_ROUND')", userId);
        long missingResume = count("SELECT count(*) FROM resumes WHERE user_id = ? AND is_active = true AND type = 'MASTER'", userId) == 0 ? 1 : 0;
        long failedOutcomes = count("SELECT count(*) FROM career_outcomes WHERE user_id = ? AND outcome IN ('REJECTED','NO_RESPONSE','FAILED')", userId)
                + count("SELECT count(*) FROM applications WHERE user_id = ? AND stage IN ('REJECTED','GHOSTED')", userId);

        UUID runId = UUID.randomUUID();
        jdbc.update("INSERT INTO career_agent_runs(id,user_id,status,goal,summary) VALUES (?,?,'ACTIVE',?,?)",
                runId, userId, goal, "Plan generated from current profile, match, application and feedback data.");

        List<TaskSeed> tasks = new ArrayList<>();
        if (missingResume > 0) tasks.add(new TaskSeed("PROFILE_AGENT", "Build your source-of-truth career profile",
                "No active master resume is available, so downstream matching and tailoring are unreliable.",
                "Upload one accurate master resume and verify skills, dates, education and project metrics.", "CRITICAL"));
        if (highMatches > 0) tasks.add(new TaskSeed("OPPORTUNITY_AGENT", "Review high-fit opportunities",
                highMatches + " open matches have an ATS score of at least 75.",
                "Review the strongest matches, reject false positives, then prepare applications only for roles you genuinely fit.", "HIGH"));
        else if (matches == 0) tasks.add(new TaskSeed("DISCOVERY_AGENT", "Seed the opportunity pipeline",
                "There are no scored job matches yet.",
                "Configure permitted job sources and run discovery for your target roles, locations and experience level.", "HIGH"));
        else tasks.add(new TaskSeed("MATCH_AGENT", "Improve match quality",
                "No open high-fit matches are currently available.",
                "Review target titles, locations and required skills; refresh discovery after updating your preferences.", "MEDIUM"));
        if (prepared > 0) tasks.add(new TaskSeed("APPLICATION_AGENT", "Convert prepared applications into real submissions",
                prepared + " applications are still marked PREPARED.",
                "Open each employer portal, verify every answer and attachment, and submit manually or through an explicitly approved supported flow.", "HIGH"));
        else if (applications == 0 && highMatches > 0) tasks.add(new TaskSeed("APPLICATION_AGENT", "Create your first quality application",
                "You have high-fit matches but no tracked applications.",
                "Choose one high-fit role, tailor the resume truthfully, inspect the final PDF and submit through the employer's permitted process.", "HIGH"));
        if (interviews > 0) tasks.add(new TaskSeed("INTERVIEW_AGENT", "Prepare for active interview stages",
                interviews + " applications are in assessment or interview stages.",
                "For each active process, prepare role-specific stories, core technical topics and questions for the interviewer.", "CRITICAL"));
        if (failedOutcomes >= 3) tasks.add(new TaskSeed("LEARNING_AGENT", "Diagnose repeated negative outcomes",
                "Your feedback log contains " + failedOutcomes + " negative outcomes.",
                "Compare outcomes by role family, ATS fit and interview stage. Narrow targeting or close a concrete skill gap before increasing application volume.", "HIGH"));
        tasks.add(new TaskSeed("CAREER_STRATEGY_AGENT", "Run a weekly career strategy review",
                "A strong pipeline needs deliberate prioritization, not indiscriminate application volume.",
                "Set a weekly target for qualified applications, interview preparation and one measurable skill improvement; review conversion rates every week.", "MEDIUM"));

        // The local-first AI planner can reorder and refine the deterministic candidate plan.
        // If the configured model is unavailable or returns malformed output, the safe rules-based
        // plan above remains usable; orchestration never depends on a paid provider.
        List<TaskSeed> refined = refinePlanWithAi(userId, goal, matches, highMatches, applications, prepared, interviews, failedOutcomes, tasks);
        for (TaskSeed t : refined) {
            jdbc.update("INSERT INTO career_agent_tasks(id,run_id,user_id,agent_type,title,rationale,recommended_action,priority,status) VALUES (?,?,?,?,?,?,?,?,'READY')",
                    UUID.randomUUID(), runId, userId, t.agent, t.title, t.rationale, t.action, t.priority);
        }
        return runDetails(userId, runId);
    }

    @Transactional(readOnly = true)
    public Map<String,Object> runDetails(UUID userId, UUID runId) {
        List<Map<String,Object>> runs = jdbc.query("SELECT id,status,goal,summary,created_at,completed_at FROM career_agent_runs WHERE user_id=? AND id=?",
                (rs,n) -> runMap(rs), userId, runId);
        if (runs.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Career plan not found");
        List<Map<String,Object>> tasks = jdbc.query("SELECT id,agent_type,title,rationale,recommended_action,priority,status,attempts,max_attempts,last_error,result,created_at,updated_at FROM career_agent_tasks WHERE user_id=? AND run_id=? ORDER BY CASE priority WHEN 'CRITICAL' THEN 0 WHEN 'HIGH' THEN 1 WHEN 'MEDIUM' THEN 2 ELSE 3 END, created_at",
                (rs,n) -> taskMap(rs), userId, runId);
        return Map.of("run", runs.get(0), "tasks", tasks);
    }

    @Transactional(readOnly = true)
    public List<Map<String,Object>> runs(UUID userId) {
        List<UUID> ids = jdbc.query("SELECT id FROM career_agent_runs WHERE user_id=? ORDER BY created_at DESC LIMIT 30", (rs,n)->rs.getObject(1,UUID.class), userId);
        return ids.stream().map(id -> runDetails(userId,id)).toList();
    }

    @Transactional
    public List<Map<String,Object>> saveMemory(UUID userId, String key, String category, String content) {
        String safeKey = key.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]", "-");
        if (safeKey.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Memory key must contain letters or numbers");
        jdbc.update("INSERT INTO career_memory(user_id,memory_key,category,content,source,confidence) VALUES (?,?,?,?, 'USER',1.0) ON CONFLICT(user_id,memory_key) DO UPDATE SET category=EXCLUDED.category,content=EXCLUDED.content,updated_at=now()",
                userId, safeKey, category.trim().toUpperCase(Locale.ROOT), content.trim());
        return memories(userId);
    }

    @Transactional(readOnly = true)
    public List<Map<String,Object>> memories(UUID userId) {
        return jdbc.query("SELECT id,memory_key,category,content,source,confidence,created_at,updated_at FROM career_memory WHERE user_id=? ORDER BY updated_at DESC",
                (rs,n)->Map.of("id",rs.getObject("id"),"key",rs.getString("memory_key"),"category",rs.getString("category"),"content",rs.getString("content"),"source",rs.getString("source"),"confidence",rs.getBigDecimal("confidence"),"updatedAt",rs.getTimestamp("updated_at").toInstant()), userId);
    }

    @Transactional
    public void deleteMemory(UUID userId, UUID memoryId) {
        int changed = jdbc.update("DELETE FROM career_memory WHERE user_id=? AND id=?", userId, memoryId);
        if (changed == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Career memory not found");
    }

    public Map<String,Object> executeTask(UUID userId, UUID taskId) {
        Map<String,Object> task;
        try { task = jdbc.queryForMap("SELECT agent_type,title,rationale,recommended_action,attempts,max_attempts FROM career_agent_tasks WHERE id=? AND user_id=?", taskId, userId); }
        catch (org.springframework.dao.EmptyResultDataAccessException ex) { throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Task not found"); }
        int attempts = ((Number) task.get("attempts")).intValue();
        int maxAttempts = ((Number) task.get("max_attempts")).intValue();
        if (attempts >= maxAttempts) throw new ResponseStatusException(HttpStatus.CONFLICT, "Agent retry limit reached");
        UUID executionToken = UUID.randomUUID();
        int claimed = jdbc.update("UPDATE career_agent_tasks SET status='RUNNING',execution_token=?,attempts=attempts+1,updated_at=now() WHERE id=? AND user_id=? AND status IN ('READY','BLOCKED') AND attempts < max_attempts",
                executionToken, taskId, userId);
        if (claimed == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Task is not ready to execute");
        String memories = jdbc.query("SELECT category,content FROM career_memory WHERE user_id=? ORDER BY updated_at DESC LIMIT 20",
                (rs,n) -> rs.getString("category") + ": " + rs.getString("content"), userId).stream().reduce("",(a,b)->a+"\n- "+b);
        String resume = jdbc.query("SELECT raw_text FROM resumes WHERE user_id=? AND type='MASTER' AND is_active=true ORDER BY created_at DESC LIMIT 1",
                rs -> rs.next() ? limit(Objects.toString(rs.getString(1), ""), 6000) : "No active master resume", userId);
        String opportunities = jdbc.query("SELECT j.title,j.company,j.location,j.description,jm.ats_score,jm.matched_skills,jm.missing_skills FROM job_matches jm JOIN jobs j ON j.id=jm.job_id WHERE jm.user_id=? AND jobos_matches_target_title(jm.user_id,j.title) AND j.closed_at IS NULL AND (j.deadline IS NULL OR j.deadline >= current_date) AND jm.ats_score >= 50 AND jm.status IN ('NEW','BOOKMARKED') ORDER BY jm.ats_score DESC LIMIT 5",
                (rs,n) -> "- " + rs.getString("title") + " at " + rs.getString("company") + " | ATS " + rs.getInt("ats_score") + " | location " + Objects.toString(rs.getString("location"), "unknown")
                        + " | matched skills " + Objects.toString(rs.getString("matched_skills"), "") + " | missing skills " + Objects.toString(rs.getString("missing_skills"), "")
                        + " | JD excerpt: " + limit(Objects.toString(rs.getString("description"), ""), 900), userId).stream().reduce("",(a,b)->a+"\n"+b);
        String applicationPipeline = jdbc.query("SELECT j.title,j.company,a.stage,a.last_activity_at FROM applications a JOIN jobs j ON j.id=a.job_id WHERE a.user_id=? ORDER BY a.last_activity_at DESC LIMIT 10",
                (rs,n) -> "- " + rs.getString("title") + " at " + rs.getString("company") + " | " + rs.getString("stage") + " | last activity " + rs.getTimestamp("last_activity_at").toInstant(), userId).stream().reduce("",(a,b)->a+"\n"+b);
        String system = "You are the " + task.get("agent_type") + " specialist inside JobOS. " + agentFocus(Objects.toString(task.get("agent_type"), "")) + " Produce a concrete work product for this task, not generic advice. "
                + "Use only the facts provided. Clearly label unknowns and assumptions. Never invent candidate experience, job facts, recruiter identities, metrics, or completed actions. "
                + "Do not send messages, submit applications, bypass CAPTCHAs/MFA, accept legal declarations, or claim an external action was completed. "
                + "Return a concise, structured result with: findings, recommended steps, verification checklist, and any missing information.";
        String prompt = "TASK: " + task.get("title") + "\nWHY: " + task.get("rationale") + "\nREQUESTED ACTION: " + task.get("recommended_action")
                + "\nUSER-SAVED CAREER MEMORY:\n" + (memories.isBlank() ? "none" : memories)
                + "\nMASTER RESUME (source of truth):\n" + resume
                + "\nCURRENT OPEN OPPORTUNITIES:\n" + (opportunities.isBlank() ? "none" : opportunities)
                + "\nAPPLICATION PIPELINE:\n" + (applicationPipeline.isBlank() ? "none" : applicationPipeline);
        try {
            String result = aiHub.chat(AiCallContext.of(AiTaskType.CAREER_ORCHESTRATION,userId), system, List.of(Map.of("role","user","content",prompt)));
            int saved = jdbc.update("UPDATE career_agent_tasks SET status='READY',execution_token=NULL,result=?,last_error=NULL,updated_at=now() WHERE id=? AND user_id=? AND status='RUNNING' AND execution_token=?",
                    result, taskId, userId, executionToken);
            if (saved == 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "This task execution lease expired or was superseded; its result was discarded");
            }
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            jdbc.update("UPDATE career_agent_tasks SET status=CASE WHEN attempts >= max_attempts THEN 'FAILED' ELSE 'READY' END,execution_token=NULL,last_error=?,updated_at=now() WHERE id=? AND user_id=? AND execution_token=?",
                    "Agent execution failed; retry after checking the configured local AI provider.", taskId, userId, executionToken);
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The specialist agent could not complete this task. Check your AI provider and retry.");
        }
        return jdbc.queryForMap("SELECT id,agent_type,title,status,attempts,max_attempts,result,last_error FROM career_agent_tasks WHERE id=? AND user_id=?", taskId, userId);
    }

    @Transactional
    public Map<String,Object> updateTask(UUID userId, UUID taskId, String action) {
        String normalizedAction = action == null ? "" : action.trim().toUpperCase(Locale.ROOT);
        String next = switch (normalizedAction) {
            case "START" -> "IN_PROGRESS";
            case "COMPLETE" -> "COMPLETED";
            case "BLOCK" -> "BLOCKED";
            case "CANCEL" -> "CANCELLED";
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported task action");
        };
        List<String> allowedFrom = switch (normalizedAction) {
            case "START" -> List.of("READY", "BLOCKED");
            case "COMPLETE" -> List.of("READY", "IN_PROGRESS", "BLOCKED", "RUNNING");
            case "BLOCK" -> List.of("READY", "IN_PROGRESS");
            case "CANCEL" -> List.of("READY", "IN_PROGRESS", "BLOCKED", "RUNNING");
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported task action");
        };
        String placeholders = String.join(",", java.util.Collections.nCopies(allowedFrom.size(), "?"));
        String sql = "UPDATE career_agent_tasks SET status=?, execution_token=NULL, updated_at=now(), "
                + "completed_at=CASE WHEN ?='COMPLETED' THEN now() ELSE completed_at END "
                + "WHERE id=? AND user_id=? AND status IN (" + placeholders + ")";
        List<Object> args = new ArrayList<>();
        args.add(next); args.add(next); args.add(taskId); args.add(userId); args.addAll(allowedFrom);
        int updated = jdbc.update(sql, args.toArray());
        if (updated == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Task not found or its current status does not allow this action");
        refreshRunStatus(taskId, userId);
        return jdbc.queryForMap("SELECT id,agent_type,title,status,attempts,max_attempts FROM career_agent_tasks WHERE id=? AND user_id=?", taskId, userId);
    }

    private void refreshRunStatus(UUID taskId, UUID userId) {
        jdbc.update("UPDATE career_agent_runs r SET "
                + "status=CASE "
                + "WHEN EXISTS (SELECT 1 FROM career_agent_tasks t WHERE t.run_id=r.id AND t.status IN ('READY','RUNNING','IN_PROGRESS','BLOCKED')) THEN 'ACTIVE' "
                + "WHEN EXISTS (SELECT 1 FROM career_agent_tasks t WHERE t.run_id=r.id AND t.status='FAILED') THEN 'PARTIAL' "
                + "ELSE 'COMPLETED' END, "
                + "completed_at=CASE WHEN EXISTS (SELECT 1 FROM career_agent_tasks t WHERE t.run_id=r.id AND t.status IN ('READY','RUNNING','IN_PROGRESS','BLOCKED')) THEN NULL ELSE COALESCE(r.completed_at,now()) END "
                + "WHERE r.id=(SELECT run_id FROM career_agent_tasks WHERE id=? AND user_id=?) AND r.user_id=?",
                taskId, userId, userId);
    }

    @Transactional
    public void recordOutcome(UUID userId, UUID taskId, String outcome, String notes) {
        Map<String,Object> task;
        try { task = jdbc.queryForMap("SELECT agent_type FROM career_agent_tasks WHERE id=? AND user_id=?", taskId, userId); }
        catch (org.springframework.dao.EmptyResultDataAccessException ex) { throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Task not found"); }
        String normalized = outcome.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("POSITIVE","NEGATIVE","REJECTED","NO_RESPONSE","INTERVIEW","OFFER","FAILED","LEARNED").contains(normalized))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported outcome value");
        jdbc.update("INSERT INTO career_outcomes(user_id,task_id,agent_type,outcome,notes) VALUES (?,?,?,?,?)",
                userId, taskId, task.get("agent_type"), normalized, notes);
    }

    @Scheduled(fixedDelayString = "${jobos.career-orchestrator.recovery-interval-ms:120000}")
    @Transactional
    public void recoverStaleTasks() {
        int recovered = jdbc.update("UPDATE career_agent_tasks SET status=CASE WHEN attempts >= max_attempts THEN 'FAILED' ELSE 'READY' END, execution_token=NULL, last_error='Recovered after stale AI execution lease expired', updated_at=now() WHERE status='RUNNING' AND execution_token IS NOT NULL AND updated_at < now() - interval '10 minutes'");
        if (recovered > 0) log.warn("Career orchestrator recovered {} stale tasks", recovered);
        jdbc.update("UPDATE career_agent_runs r SET status=CASE WHEN EXISTS (SELECT 1 FROM career_agent_tasks t WHERE t.run_id=r.id AND t.status IN ('READY','RUNNING','IN_PROGRESS','BLOCKED')) THEN 'ACTIVE' WHEN EXISTS (SELECT 1 FROM career_agent_tasks t WHERE t.run_id=r.id AND t.status='FAILED') THEN 'PARTIAL' ELSE 'COMPLETED' END, completed_at=CASE WHEN NOT EXISTS (SELECT 1 FROM career_agent_tasks t WHERE t.run_id=r.id AND t.status IN ('READY','RUNNING','IN_PROGRESS','BLOCKED')) THEN COALESCE(r.completed_at,now()) ELSE NULL END WHERE r.status IN ('ACTIVE','PLANNED')");
    }


    private List<TaskSeed> refinePlanWithAi(UUID userId, String goal, long matches, long highMatches,
                                             long applications, long prepared, long interviews,
                                             long negativeOutcomes, List<TaskSeed> fallback) {
        String memoryContext = jdbc.query("SELECT category, content FROM career_memory WHERE user_id=? ORDER BY updated_at DESC LIMIT 20",
                (rs,n) -> rs.getString("category") + ": " + rs.getString("content"), userId).stream().reduce("", (a,b) -> a + "\n- " + b);
        String outcomeContext = jdbc.query("SELECT agent_type, outcome, count(*) AS total FROM career_outcomes WHERE user_id=? GROUP BY agent_type,outcome UNION ALL SELECT 'APPLICATION_PIPELINE',stage,count(*) FROM applications WHERE user_id=? AND stage IN ('OFFER','REJECTED','GHOSTED','OA','ASSIGNMENT','HR_ROUND','TECHNICAL','MANAGER_ROUND') GROUP BY stage ORDER BY total DESC LIMIT 16",
                (rs,n) -> rs.getString("agent_type") + " / " + rs.getString("outcome") + ": " + rs.getLong("total"), userId, userId).stream().reduce("", (a,b) -> a + "\n- " + b);
        String data = "goal=" + goal + "\njobMatches=" + matches + "\nhighFitOpenMatches=" + highMatches
                + "\napplications=" + applications + "\npreparedApplications=" + prepared
                + "\nactiveInterviewStages=" + interviews + "\nnegativeRecordedOutcomes=" + negativeOutcomes
                + "\nuserCareerMemory=" + (memoryContext.isBlank() ? "none" : memoryContext)
                + "\nrecordedOutcomes=" + (outcomeContext.isBlank() ? "none" : outcomeContext);
        String system = "You are the planning component of a career operating system. Produce a realistic, prioritized next-action plan from the supplied facts only. "
                + "Never invent job listings, candidate skills, metrics, recruiter identities, or completed actions. "
                + "Do not recommend bypassing CAPTCHA, MFA, consent, legal declarations, or site restrictions. "
                + "Never auto-submit applications or send external messages. Output JSON with a top-level tasks array; each item has agentType, title, rationale, recommendedAction, priority. "
                + "Allowed agentType: DISCOVERY_AGENT, MATCH_AGENT, PROFILE_AGENT, OPPORTUNITY_AGENT, APPLICATION_AGENT, INTERVIEW_AGENT, LEARNING_AGENT, CAREER_STRATEGY_AGENT. "
                + "Allowed priority: CRITICAL, HIGH, MEDIUM, LOW. Maximum 7 tasks. Keep each field concise.";
        try {
            JsonNode root = aiHub.generateJson(AiCallContext.of(AiTaskType.CAREER_ORCHESTRATION, userId), system, data);
            JsonNode array = root == null ? null : root.get("tasks");
            if (array == null || !array.isArray() || array.isEmpty()) return fallback;
            List<TaskSeed> result = new ArrayList<>();
            Set<String> allowedAgents = Set.of("DISCOVERY_AGENT","MATCH_AGENT","PROFILE_AGENT","OPPORTUNITY_AGENT","APPLICATION_AGENT","INTERVIEW_AGENT","LEARNING_AGENT","CAREER_STRATEGY_AGENT");
            Set<String> allowedPriorities = Set.of("CRITICAL","HIGH","MEDIUM","LOW");
            for (JsonNode node : array) {
                if (result.size() >= 7) break;
                String agent = text(node,"agentType").toUpperCase(Locale.ROOT);
                String priority = text(node,"priority").toUpperCase(Locale.ROOT);
                String title = text(node,"title"); String rationale = text(node,"rationale"); String action = text(node,"recommendedAction");
                if (!allowedAgents.contains(agent) || !allowedPriorities.contains(priority) || title.isBlank() || rationale.isBlank() || action.isBlank()) continue;
                result.add(new TaskSeed(agent, limit(title,180), limit(rationale,1500), limit(action,2000), priority));
            }
            return result.isEmpty() ? fallback : result;
        } catch (RuntimeException ex) {
            log.info("Career AI planner unavailable; using deterministic plan ({})", ex.getClass().getSimpleName());
            return fallback;
        }
    }

    private String agentFocus(String agentType) {
        return switch (agentType) {
            case "DISCOVERY_AGENT", "OPPORTUNITY_AGENT" -> "Focus on source quality, role relevance, location, recency and evidence. Never claim to have scraped or verified a live vacancy unless the supplied data proves it.";
            case "MATCH_AGENT" -> "Focus on explicit job requirements, candidate evidence, missing skills and false-positive risks. Do not treat an ATS score as a hiring probability.";
            case "PROFILE_AGENT" -> "Focus on resume truthfulness, consistency, measurable evidence and gaps. Never fabricate credentials, dates, tools or performance metrics.";
            case "APPLICATION_AGENT" -> "Focus on application readiness, truthful form answers, tailored-document QA and auditability. Submission remains a human-approved action.";
            case "INTERVIEW_AGENT" -> "Focus on role-specific technical and behavioral preparation, STAR evidence, likely evaluation areas and practice exercises.";
            case "LEARNING_AGENT" -> "Focus on observed outcomes and repeatable evidence. Recommend the smallest skill or targeting change supported by the data.";
            default -> "Focus on prioritization, measurable weekly outcomes and reducing low-value work.";
        };
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || value.isNull() ? "" : value.asText("").trim();
    }
    private String limit(String value, int max) { return value.length() <= max ? value : value.substring(0,max); }

    private long count(String sql, UUID userId) { Long n = jdbc.queryForObject(sql, Long.class, userId); return n == null ? 0 : n; }
    private Map<String,Object> runMap(ResultSet rs) throws SQLException {
        Map<String,Object> m = new LinkedHashMap<>(); m.put("id",rs.getObject("id"));m.put("status",rs.getString("status"));m.put("goal",rs.getString("goal"));m.put("summary",Objects.toString(rs.getString("summary"),""));m.put("createdAt",rs.getTimestamp("created_at").toInstant());m.put("completedAt",rs.getTimestamp("completed_at") == null ? null : rs.getTimestamp("completed_at").toInstant());return m;
    }
    private Map<String,Object> taskMap(ResultSet rs) throws SQLException {
        Map<String,Object> m = new LinkedHashMap<>();m.put("id",rs.getObject("id"));m.put("agentType",rs.getString("agent_type"));m.put("title",rs.getString("title"));m.put("rationale",rs.getString("rationale"));m.put("recommendedAction",rs.getString("recommended_action"));m.put("priority",rs.getString("priority"));m.put("status",rs.getString("status"));m.put("attempts",rs.getInt("attempts"));m.put("maxAttempts",rs.getInt("max_attempts"));m.put("lastError",rs.getString("last_error"));m.put("result",rs.getString("result"));m.put("createdAt",rs.getTimestamp("created_at").toInstant());m.put("updatedAt",rs.getTimestamp("updated_at").toInstant());return m;
    }
    private List<Map<String,Object>> agentCatalog() {
        return List.of(
                Map.of("id","DISCOVERY_AGENT","name","Discovery Coordinator","purpose","Refresh permitted sources and keep the opportunity pipeline current"),
                Map.of("id","OPPORTUNITY_AGENT","name","Opportunity Scout","purpose","Review shortlisted opportunities for relevance, quality and application value"),
                Map.of("id","MATCH_AGENT","name","Match Intelligence","purpose","Prioritize roles by evidence-based fit"),
                Map.of("id","PROFILE_AGENT","name","Career Profile","purpose","Maintain the source-of-truth candidate profile"),
                Map.of("id","APPLICATION_AGENT","name","Application Strategist","purpose","Move qualified roles through preparation and tracking"),
                Map.of("id","INTERVIEW_AGENT","name","Interview Coach","purpose","Prepare for active interview stages"),
                Map.of("id","LEARNING_AGENT","name","Learning Analyst","purpose","Convert repeated negative outcomes into targeted improvements"),
                Map.of("id","CAREER_STRATEGY_AGENT","name","Career Strategist","purpose","Coordinate weekly priorities and focus"));
    }
    private record TaskSeed(String agent,String title,String rationale,String action,String priority) {}
}
