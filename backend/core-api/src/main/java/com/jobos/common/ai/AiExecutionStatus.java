package com.jobos.common.ai;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import java.util.*;

@Service @RequiredArgsConstructor @Slf4j
public class AiExecutionStatus {
    private final JdbcTemplate jdbc;
    public record Status(String task,String policy,String provider,String model,String state,int attempt,String reason,java.time.Instant updatedAt){}
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void begin(AiCallContext ctx,UUID id,String policy){
        jdbc.update("""
            INSERT INTO ai_task_execution_status(user_id,task,execution_id,policy,state,updated_at)
            VALUES (?,?,?,?,'RESOLVING',now())
            ON CONFLICT(user_id,task) DO UPDATE SET execution_id=excluded.execution_id,policy=excluded.policy,
              provider=NULL,model=NULL,state='RESOLVING',attempt=0,reason=NULL,updated_at=now()
            """,ctx.userId(),ctx.task().name(),id,policy);
    }
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void update(AiCallContext ctx,UUID id,String provider,String model,String state,int attempt,String reason){
        jdbc.update("""
            UPDATE ai_task_execution_status SET provider=COALESCE(?,provider),model=COALESCE(?,model),state=?,attempt=?,reason=?,updated_at=now()
            WHERE user_id=? AND task=? AND execution_id=?
            """,provider,model,state,attempt,reason,ctx.userId(),ctx.task().name(),id);
    }
    @Transactional(readOnly=true)
    public List<Status> list(UUID user){
        return jdbc.query("SELECT task,policy,provider,model,state,attempt,reason,updated_at FROM ai_task_execution_status WHERE user_id=? ORDER BY task",
            (rs,n)->new Status(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getString(5),rs.getInt(6),rs.getString(7),rs.getTimestamp(8).toInstant()),user);
    }
}
