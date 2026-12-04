import { WebSocketServer } from 'ws';
import { safeValidateWebSocketChatTransportRequest, createUIMessageStream } from 'ai';
const server = new WebSocketServer({host:'127.0.0.1',port:Number(process.env.PORT ?? 18745)});
const cancelled = new Set();
server.on('connection',socket=>socket.on('message',async bytes=>{
 const result=await safeValidateWebSocketChatTransportRequest({value:JSON.parse(bytes)});
 if(!result.success) return socket.close(1002);
 const frame=result.data;
 if(frame.type==='abort') {cancelled.add(frame.requestId);return;}
 const send=msg=>socket.send(JSON.stringify({...msg,requestId:frame.requestId}));
 if(frame.type==='resume') {
  if(frame.id==='retained') {
   send({type:'chunk',sequence:0,chunk:{type:'text-delta',id:'part',delta:'retained'}});
   return send({type:'end'});
  }
  return send({type:'no-active'});
 }
 const mode=frame.messages.at(-1).parts[0].text;
 if(mode==='await-abort') {
  return send({type:'chunk',sequence:0,chunk:{type:'text-delta',id:'part',delta:frame.requestId}});
 }
 if(mode.startsWith('was-aborted:')) {
  send({type:'chunk',sequence:0,chunk:{type:'text-delta',id:'part',delta:String(cancelled.has(mode.slice(12)))}});
  return send({type:'end'});
 }
 if(mode==='gap') return send({type:'chunk',sequence:2,chunk:{type:'text-delta',id:'part',delta:'lost'}});
 if(mode==='disconnect') return socket.close(1011);
 send({type:'start'});
 const chunks=createUIMessageStream({execute({writer}) {
  writer.write({type:'text-start',id:'part'});
  writer.write({type:'text-delta',id:'part',delta:'Hello'});
  writer.write({type:'text-end',id:'part'});
 }});
 let sequence=0;
 for await(const chunk of chunks) {
  send({type:'chunk',sequence:sequence++,chunk});
 }
 send({type:'end'});
}));
