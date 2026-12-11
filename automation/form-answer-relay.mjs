import {createServer} from "node:http";
import {once} from "node:events";
import {timingSafeEqual} from "node:crypto";
export async function startFormAnswerRelay(token,forward){
 let active=null,used=0;
 const same=value=>{const a=Buffer.from(value||""),b=Buffer.from("Bearer "+token);return a.length===b.length&&timingSafeEqual(a,b);};
 const server=createServer(async(req,res)=>{
  function reply(status,body){res.writeHead(status,{"Content-Type":"application/json","Cache-Control":"no-store"});res.end(JSON.stringify(body));}
  if(req.method!=="POST"||req.url!=="/answer"||!same(req.headers.authorization)||!active)return reply(403,{error:"No authorized application command"});
  if(used>=6||Date.parse(active.expiresAt)-Date.now()<30000)return reply(429,{error:"Application AI budget exhausted"});
  const command=active;
  try{
   let text="",size=0;
   for await(const chunk of req){size+=chunk.length;if(size>40000)return reply(413,{error:"Question too large"});text+=chunk.toString("utf8");}
   const body=JSON.parse(text);
   const limits={question:500,background:2000,title:200,company:200,description:5000};
   if(!body||Object.keys(body).length!==5||Object.entries(limits).some(([key,max])=>typeof body[key]!=="string"||body[key].length>max))return reply(400,{error:"Invalid form question"});
   if(active!==command||used>=6)return reply(409,{error:"Application command ended"});
   used++;
   const response=await forward({...body,commandId:command.commandId});
   if(!response.ok)return reply(502,{error:"Selected AI model unavailable. Check task status in Settings."});
   const data=await response.json();
   if(active!==command||typeof data.answer!=="string"||data.answer.length>1200)return reply(409,{error:"Question result unavailable"});
   return reply(200,{answer:data.answer});
  }catch{return reply(502,{error:"Application answer unavailable; review manually"});}
 });
 server.requestTimeout=10000;
 server.listen(0,"127.0.0.1");await once(server,"listening");
 return {port:server.address().port,activate(command){used=0;active=command?.method==="POST"&&(command.path==="/automate/session"||/^\/automate\/session\/[0-9a-f-]{36}\/continue$/.test(command.path))?command:null;},clear(){active=null;},close(){server.closeAllConnections();server.close();}};
}
