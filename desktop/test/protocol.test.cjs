const {test,before,after}=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs/promises');
const os=require('node:os');
const path=require('node:path');
const http=require('node:http');
const {createHandler,gatewayTarget,APP_ORIGIN}=require('../protocol.cjs');
let root,server,handler,last;
before(async()=>{
  root=await fs.mkdtemp(path.join(os.tmpdir(),'music-protocol-'));
  await fs.writeFile(path.join(root,'index.html'),'<html>app</html>');
  await fs.mkdir(path.join(root,'media'));
  await fs.writeFile(path.join(root,'media/test.mp4'),Buffer.from('0123456789'));
  server=http.createServer(async(req,res)=>{
    const parts=[];for await(const chunk of req)parts.push(chunk);
    last={url:req.url,method:req.method,headers:req.headers,body:Buffer.concat(parts).toString()};
    if(req.url==='/song/redirect'){res.writeHead(302,{location:'http://192.168.0.1/private'});res.end();return;}
    if(req.headers.range){res.writeHead(206,{'content-range':'bytes 0-2/10','content-type':'audio/mpeg'});res.end('012');return;}
    res.writeHead(200,{'content-type':'application/json'});res.end(JSON.stringify(last));
  });
  await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
  handler=createHandler({root,target:'http://127.0.0.1:'+server.address().port});
});
after(async()=>{await new Promise(resolve=>server.close(resolve));await fs.rm(root,{recursive:true,force:true});});
const req=(route,options)=>new Request(APP_ORIGIN+route,options);
test('only loopback gateway targets are accepted',()=>{
  for(const u of ['https://example.com','http://127.0.0.1@evil.test','http://127.0.0.1/admin','file:///tmp/a'])assert.throws(()=>gatewayTarget(u));
  assert.equal(gatewayTarget('http://localhost:48080'),'http://127.0.0.1:48080');
});
test('known Vue routes load HTML; missing assets and media remain 404',async()=>{
  assert.equal(await (await handler(req('/profile'))).text(),'<html>app</html>');
  for(const url of ['/assets/missing.js','/media/missing.mp4','/bad-route'])assert.equal((await handler(req(url))).status,404);
});
test('paths cannot escape assets, including symlinks',async()=>{
  assert.equal((await handler(req('/%2e%2e%2fsecret'))).status,400);
  await fs.symlink('/etc/passwd',path.join(root,'escape.txt'));
  assert.equal((await handler(req('/escape.txt'))).status,403);
  assert.equal((await handler(new Request('music-dreamer://evil/profile'))).status,403);
});
test('untrusted embedded frames cannot read local API',async()=>{
  const request=req('/api/user/me');request.initiatorOrigin='https://evil.test';
  assert.equal((await handler(request)).status,403);
});
test('media byte ranges return exact bytes, suffix and invalid 416',async()=>{
  for(const [range,expected] of [['bytes=0-2','012'],['bytes=7-','789'],['bytes=-1','9'],['bytes=-50','0123456789']]){
    const response=await handler(req('/media/test.mp4',{headers:{range}}));assert.equal(response.status,206);assert.equal(await response.text(),expected);
  }
  for(const range of ['bytes=12-','bytes=-0','bytes=3-2','bytes=0-1,3-4'])assert.equal((await handler(req('/media/test.mp4',{headers:{range}}))).status,416);
  const head=await handler(req('/media/test.mp4',{method:'HEAD'}));assert.equal(head.headers.get('content-length'),'10');assert.equal(await head.text(),'');
});
test('JSON and bearer token are forwarded without cookies or foreign origins',async()=>{
  const response=await handler(req('/api/auth/login?q=1',{method:'POST',headers:{authorization:'Bearer test',origin:'https://foreign.test',cookie:'secret=1','content-type':'application/json'},body:'{"demo":true}'}));
  assert.equal(response.status,200);await response.text();assert.equal(last.method,'POST');assert.equal(last.body,'{"demo":true}');assert.equal(last.url,'/auth/login?q=1');
  assert.equal(last.headers.authorization,'Bearer test');assert.equal(last.headers.origin,undefined);assert.equal(last.headers.cookie,undefined);
});
test('multipart uploads preserve boundaries and binary data',async()=>{
  const form=new FormData();form.append('file',new Blob(['upload bytes']),'test.wav');
  await (await handler(req('/api/file/upload/song',{method:'POST',body:form}))).text();
  assert.match(last.headers['content-type'],/^multipart\/form-data; boundary=/);assert.match(last.body,/filename="test.wav"/);assert.match(last.body,/upload bytes/);
});
test('upstream range responses preserve 206 and bytes',async()=>{
  const response=await handler(req('/api/file/song/10/audio',{headers:{range:'bytes=0-2'}}));
  assert.equal(response.status,206);assert.equal(response.headers.get('content-range'),'bytes 0-2/10');assert.equal(await response.text(),'012');
});
test('redirects and non-business endpoints cannot turn into arbitrary proxying',async()=>{
  assert.equal((await handler(req('/api/song/redirect'))).status,502);
  assert.equal((await handler(req('/api/http://evil.test'))).status,403);
  assert.equal((await handler(req('/api/song/%2e%2e%2fadmin'))).status,400);
});
test('unavailable backend produces a retryable JSON error',async()=>{
  const offline=createHandler({root,target:'http://127.0.0.1:1'});const response=await offline(req('/api/user/me'));
  assert.equal(response.status,503);assert.match((await response.json()).msg,/先启动/);
});
