// 仅用于本次启动的Electron测试进程；正常客户端不启用调试端口。
(async()=>{
  const [port,expression]=process.argv.slice(2);
  if(!/^\d+$/.test(port||'')||!expression)throw new Error('需要本机Inspector端口及检查表达式');
  const targets=await(await fetch('http://127.0.0.1:'+port+'/json/list')).json();
  const target=targets.find(t=>t.webSocketDebuggerUrl);
  if(!target)throw new Error('未找到本次测试进程Inspector');
  const ws=new WebSocket(target.webSocketDebuggerUrl);
  const result=await new Promise((resolve,reject)=>{
    const timeout=setTimeout(()=>{ws.close();reject(new Error('Inspector检查超时'));},15000);
    ws.onopen=()=>ws.send(JSON.stringify({id:1,method:'Runtime.evaluate',params:{expression,returnByValue:true,awaitPromise:true}}));
    ws.onerror=()=>{clearTimeout(timeout);reject(new Error('无法连接Inspector'));};
    ws.onmessage=event=>{
      const message=JSON.parse(event.data);if(message.id!==1)return;
      clearTimeout(timeout);ws.close();
      if(message.error||message.result.exceptionDetails)reject(new Error(JSON.stringify(message.error||message.result.exceptionDetails)));
      else resolve(message.result.result.value);
    };
  });
  console.log(JSON.stringify(result));
})().catch(error=>{console.error(error.message);process.exitCode=1;});
