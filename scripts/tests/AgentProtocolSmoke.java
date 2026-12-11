import com.jobos.browseragent.service.AgentProtocol;
import java.util.UUID;
public class AgentProtocolSmoke {
  public static void main(String[] args){
    String a=AgentProtocol.issueToken(),b=AgentProtocol.issueToken(),session=UUID.randomUUID().toString();
    if(!AgentProtocol.validToken(a)||a.equals(b)||AgentProtocol.digest(a).length()!=64)throw new AssertionError("token protocol");
    if(!AgentProtocol.isAllowed("POST","/automate/session")||!AgentProtocol.isAllowed("GET","/automate/session/"+session)||!AgentProtocol.isAllowed("POST","/automate/session/"+session+"/submit"))throw new AssertionError("valid actions");
    if(AgentProtocol.isAllowed("POST","/automate/session/"+session+"/interaction")||AgentProtocol.isAllowed("POST","https://example.org")||AgentProtocol.isAllowed("POST","/automate/session/"+session+"/submit?x=1"))throw new AssertionError("unsafe actions");
    if(!session.equals(AgentProtocol.sessionId("/automate/session/"+session+"/refill")))throw new AssertionError("session route");
    System.out.println("PASS: Java agent protocol smoke checks");
  }
}
