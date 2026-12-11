package com.jobos.browseragent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.auth.entity.User;
import com.jobos.auth.repository.UserRepository;
import com.jobos.browseragent.service.AgentProtocol;
import com.jobos.browseragent.service.BrowserAgentService;
import com.jobos.common.crypto.AesGcmSecretCipher;
import com.jobos.common.exception.AuthException;
import com.jobos.common.ratelimit.RateLimiter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="JOBOS_TEST_POSTGRES_URL",matches=".+")
class BrowserAgentPostgresTest {
    @Test
    void encryptedSingleDeliveryIsAccountScopedAndRevocationKeepsSessionRouting() throws Exception {
        String url=System.getenv("JOBOS_TEST_POSTGRES_URL"),schema="agent_test_"+UUID.randomUUID().toString().replace("-","");
        try(var connection=DriverManager.getConnection(url);var sql=connection.createStatement()){
            sql.execute("CREATE SCHEMA "+schema);
            try {
                sql.execute("SET search_path TO "+schema);
                sql.execute("CREATE TABLE users(id UUID PRIMARY KEY,email_verified BOOLEAN NOT NULL,deleted_at TIMESTAMPTZ)");
                sql.execute("CREATE TABLE application_copilot_sessions(session_id VARCHAR(64) PRIMARY KEY)");
                try(var migration=getClass().getResourceAsStream("/db/migration/V47__desktop_browser_agent.sql")){
                    assertNotNull(migration);sql.execute(new String(migration.readAllBytes(),StandardCharsets.UTF_8));
                }
                var ds=new DriverManagerDataSource(url+(url.contains("?")?"&":"?")+"currentSchema="+schema);
                var jdbc=new JdbcTemplate(ds);var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
                var users=mock(UserRepository.class);var limiter=mock(RateLimiter.class);
                when(limiter.tryAcquire(anyString(),anyInt(),any())).thenReturn(true);
                UUID first=UUID.randomUUID(),second=UUID.randomUUID();
                for(UUID user:new UUID[]{first,second}){
                    jdbc.update("INSERT INTO users(id,email_verified) VALUES (?,true)",user);
                    when(users.findActiveByIdForUpdate(user)).thenReturn(Optional.of(User.builder().id(user).emailVerified(true).build()));
                }
                var mapper=new ObjectMapper();var cipher=new AesGcmSecretCipher(Base64.getEncoder().encodeToString(new byte[32]));
                var service=new BrowserAgentService(jdbc,users,cipher,mapper,limiter,true);
                UUID unverified=UUID.randomUUID();
                jdbc.update("INSERT INTO users(id,email_verified) VALUES (?,false)",unverified);
                when(users.findActiveByIdForUpdate(unverified)).thenReturn(Optional.of(User.builder().id(unverified).emailVerified(false).build()));
                assertThrows(AuthException.class,()->tx.execute(s->service.pair(unverified,"strict")));
                var local=new BrowserAgentService(jdbc,users,cipher,mapper,limiter,true,false,java.time.Instant.now().plusSeconds(600).toString());
                var testDevice=tx.execute(s->local.pair(unverified,"local test"));
                assertNotNull(testDevice);
                assertNull(tx.execute(s->local.poll(testDevice.token())));
                assertThrows(AuthException.class,()->tx.execute(s->service.poll(testDevice.token())));
                tx.executeWithoutResult(s->local.revoke(unverified));
                assertThrows(AuthException.class,()->tx.execute(s->local.poll(testDevice.token())));
                var a=tx.execute(s->service.pair(first,"first"));var b=tx.execute(s->service.pair(second,"second"));
                assertNotNull(a);assertNotNull(b);
                assertEquals(AgentProtocol.digest(a.token()),jdbc.queryForObject("SELECT token_digest FROM browser_agent_devices WHERE id=?",String.class,a.deviceId()));
                assertThrows(AuthException.class,()->tx.execute(s->service.pair(first,"duplicate")));
                assertNull(tx.execute(s->service.poll(a.token())));assertNull(tx.execute(s->service.poll(b.token())));
                assertTrue(service.status(first).online());assertEquals(a.deviceId(),service.prepareStart(first));
                var executor=Executors.newSingleThreadExecutor();
                try {
                    var future=executor.submit(()->service.invoke(first,a.deviceId(),"POST","/automate/session",Map.of("ownerId",first.toString(),"resume","private resume fixture")));
                    BrowserAgentService.AgentCommand work=null;
                    long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
                    while(work==null&&System.nanoTime()<until){
                        assertNull(tx.execute(s->service.poll(b.token())));work=tx.execute(s->service.poll(a.token()));if(work==null)Thread.sleep(50);
                    }
                    assertNotNull(work);UUID commandId=work.commandId();assertEquals(first.toString(),work.body().get("ownerId").asText());
                    assertNull(jdbc.queryForObject("SELECT payload FROM browser_agent_commands WHERE id=?",byte[].class,commandId));
                    assertNull(tx.execute(s->service.poll(a.token())));
                    assertThrows(AuthException.class,()->tx.executeWithoutResult(s->service.complete(b.token(),commandId,200,mapper.createObjectNode())));
                    var resultBody=mapper.createObjectNode().put("status","AWAITING_REVIEW");
                    tx.executeWithoutResult(s->service.complete(a.token(),commandId,200,resultBody));
                    assertEquals(resultBody,future.get(10,TimeUnit.SECONDS).body());
                    assertNull(jdbc.queryForObject("SELECT result FROM browser_agent_commands WHERE id=?",byte[].class,commandId));
                    assertThrows(AuthException.class,()->tx.executeWithoutResult(s->service.complete(a.token(),commandId,200,resultBody)));
                    String localSession=UUID.randomUUID().toString();service.bindSession(first,a.deviceId(),localSession);
                    assertEquals(a.deviceId(),service.sessionDevice(first,localSession));assertNull(service.sessionDevice(second,localSession));
                    tx.executeWithoutResult(s->service.revoke(first));
                    assertThrows(AuthException.class,()->tx.execute(s->service.poll(a.token())));
                    assertNull(service.prepareStart(first));assertEquals(a.deviceId(),service.sessionDevice(first,localSession));
                    assertThrows(AuthException.class,()->service.invoke(first,a.deviceId(),"GET","/automate/session/"+localSession,null));
                } finally {executor.shutdownNow();executor.awaitTermination(5,TimeUnit.SECONDS);}
            } finally {sql.execute("DROP SCHEMA "+schema+" CASCADE");}
        }
    }
}
