package com.jobos.browseragent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.auth.entity.User;
import com.jobos.auth.repository.UserRepository;
import com.jobos.browseragent.service.BrowserAgentService;
import com.jobos.common.crypto.SecretCipher;
import com.jobos.common.exception.AuthException;
import com.jobos.common.ratelimit.RateLimiter;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BrowserAgentTestPairingTest {
    @Test void unverifiedPairingRemainsDeniedByDefaultInProductionAndAfterExpiry() {
        UUID id=UUID.randomUUID();
        var jdbc=mock(JdbcTemplate.class); var users=mock(UserRepository.class);
        var cipher=mock(SecretCipher.class); var mapper=new ObjectMapper(); var rate=mock(RateLimiter.class);
        when(rate.tryAcquire(anyString(),anyInt(),any())).thenReturn(true);
        when(users.findActiveByIdForUpdate(id)).thenReturn(Optional.of(User.builder().id(id).emailVerified(false).build()));
        String future=Instant.now().plusSeconds(600).toString();
        var strict=new BrowserAgentService(jdbc,users,cipher,mapper,rate,true);
        var prod=new BrowserAgentService(jdbc,users,cipher,mapper,rate,true,true,future);
        var expired=new BrowserAgentService(jdbc,users,cipher,mapper,rate,true,false,Instant.now().minusSeconds(60).toString());
        for(var service:List.of(strict,prod,expired)) {
            assertEquals("BROWSER_AGENT_EMAIL_REQUIRED",assertThrows(AuthException.class,()->service.pair(id,"test")).getErrorCode());
        }
        verifyNoInteractions(jdbc);
        var local=new BrowserAgentService(jdbc,users,cipher,mapper,rate,true,false,future);
        var paired=local.pair(id,"test");
        assertEquals(id,paired.userId());
        assertNotNull(paired.token());
        assertTrue(paired.token().length()>=32);
        verify(jdbc).update(eq("INSERT INTO browser_agent_devices(id,user_id,label,token_digest) VALUES (?,?,?,?)"),eq(paired.deviceId()),eq(id),eq("test"),anyString());
    }
}
