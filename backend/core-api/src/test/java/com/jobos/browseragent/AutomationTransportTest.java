package com.jobos.browseragent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobos.browseragent.service.BrowserAgentService;
import com.jobos.common.exception.AuthException;
import com.jobos.copilot.dto.AutomationSessionResponse;
import com.jobos.copilot.service.AutomationTransport;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AutomationTransportTest {
    @Test
    void autoSubmitRequiresLocalBrowserBeforeDispatch() {
        var desktop=mock(BrowserAgentService.class);var cloud=mock(RestClient.class);
        var transport=new AutomationTransport(cloud,desktop,new ObjectMapper());
        UUID user=UUID.randomUUID();
        when(desktop.prepareStart(user)).thenReturn(null);

        assertEquals("LOCAL_BROWSER_REQUIRED",assertThrows(AuthException.class,()->transport.prepareStart(user)).getErrorCode());
        assertEquals("LOCAL_BROWSER_REQUIRED",assertThrows(AuthException.class,()->transport.prepareStart(user,false)).getErrorCode());
        assertEquals("LOCAL_BROWSER_REQUIRED",assertThrows(AuthException.class,()->transport.create(user,null,"/automate/session",Map.of())).getErrorCode());
        AuthException error=assertThrows(AuthException.class,()->transport.prepareStart(user,true));

        assertEquals("LOCAL_BROWSER_REQUIRED",error.getErrorCode());
        verifyNoInteractions(cloud);
    }

    @Test
    void localCreateBindsSessionAndUsesSameDeviceForFollowup() {
        var desktop=mock(BrowserAgentService.class);var cloud=mock(RestClient.class);var mapper=new ObjectMapper();
        var transport=new AutomationTransport(cloud,desktop,mapper);UUID user=UUID.randomUUID(),device=UUID.randomUUID();String session=UUID.randomUUID().toString();
        var response=new AutomationSessionResponse(session,"greenhouse","https://careers.example.org/apply","AWAITING_REVIEW",List.of(),"","ready",System.currentTimeMillis(),1,List.of(),false);
        var result=new BrowserAgentService.AgentResult(200,mapper.valueToTree(response));var body=Map.of("ownerId",user.toString());
        when(desktop.prepareStart(user)).thenReturn(device);
        when(desktop.invoke(user,device,"POST","/automate/session",body)).thenReturn(result);
        assertEquals(session,transport.create(user,transport.prepareStart(user),"/automate/session",body).id());
        verify(desktop).bindSession(user,device,session);
        when(desktop.sessionDevice(user,session)).thenReturn(device);
        when(desktop.invoke(user,device,"GET","/automate/session/"+session,null)).thenReturn(result);
        assertEquals(session,transport.session(user,session,"GET","",null).id());
        assertThrows(AuthException.class,()->transport.session(user,session,"POST","/interaction",Map.of("action","type","text","secret")));
        when(desktop.invoke(user,device,"POST","/automate/session/"+session+"/continue",null)).thenThrow(new AuthException("BROWSER_AGENT_OFFLINE","Offline"));
        assertThrows(AuthException.class,()->transport.session(user,session,"POST","/continue",null));
        verifyNoInteractions(cloud);
    }

    @Test
    void olderAgentWithoutErrorBodyReturnsActionableCapacityError() {
        var desktop=mock(BrowserAgentService.class);var cloud=mock(RestClient.class);var mapper=new ObjectMapper();
        var transport=new AutomationTransport(cloud,desktop,mapper);
        UUID user=UUID.randomUUID(),device=UUID.randomUUID();
        var body=Map.of("ownerId",user.toString());
        when(desktop.invoke(user,device,"POST","/automate/session",body))
            .thenReturn(new BrowserAgentService.AgentResult(503,null));
        assertEquals("BROWSER_AGENT_BUSY",assertThrows(AuthException.class,
            ()->transport.create(user,device,"/automate/session",body)).getErrorCode());
        verify(desktop,never()).bindSession(any(),any(),any());
        verifyNoInteractions(cloud);
    }
}
