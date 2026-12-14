const fs = require('node:fs');
const fsp = require('node:fs/promises');
const path = require('node:path');
const {Readable} = require('node:stream');

const APP_ORIGIN = 'music-dreamer://app';
const CSP = "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob: https:; media-src 'self' blob: https:; font-src 'self' data:; connect-src 'self' https:; frame-src https://embed.music.apple.com https://music.apple.com; object-src 'none'; base-uri 'none'; form-action 'self'";
const MIME = {'.html':'text/html; charset=utf-8','.js':'text/javascript; charset=utf-8','.css':'text/css; charset=utf-8','.svg':'image/svg+xml','.json':'application/json','.png':'image/png','.jpg':'image/jpeg','.jpeg':'image/jpeg','.mp4':'video/mp4','.mp3':'audio/mpeg','.wav':'audio/wav','.woff':'font/woff','.woff2':'font/woff2','.ico':'image/x-icon'};
const PAGE = /^\/(?:|login|profile|singers|singer\/\d+|studio|library|playlists|playlist\/\d+|messages|audits|online|song\/\d+|(?:mv|track)\/\d+|admin(?:\/login|\/users|\/audits|\/reviews\/(?:songs|singers))?)\/?$/;
const API = /^\/(?:auth|user|singer|song|playlist|notice|comment|file)(?:\/|$)|^\/actuator\/health$/;

function isAppUrl(value) {
  try {const u=new URL(value);return u.protocol==='music-dreamer:' && u.hostname==='app' && !u.port && !u.username && !u.password;}
  catch {return false;}
}
function gatewayTarget(value='http://127.0.0.1:48080') {
  const u=new URL(value);
  if(u.protocol!=='http:' || !['127.0.0.1','localhost'].includes(u.hostname) || u.username || u.password || u.pathname!=='/' || u.search || u.hash)
    throw new Error('桌面网关仅允许 http://127.0.0.1:端口 或 http://localhost:端口');
  u.hostname='127.0.0.1';return u.origin;
}
function jsonError(status,msg) {return new Response(JSON.stringify({code:status,msg,data:null}),{status,headers:{'content-type':'application/json; charset=utf-8','cache-control':'no-store','x-content-type-options':'nosniff'}});}
function byteRange(value,size) {
  if(!value)return null;
  const m=/^bytes=(\d*)-(\d*)$/.exec(value);
  if(!m || (!m[1]&&!m[2]) || size===0)throw new Error('range');
  let start=m[1]?Number(m[1]):Math.max(0,size-Number(m[2]));
  let end=m[1]?(m[2]?Number(m[2]):size-1):size-1;
  if(!Number.isSafeInteger(start)||!Number.isSafeInteger(end)||start<0||start>=size||end<start||(!m[1]&&Number(m[2])<=0))throw new Error('range');
  return {start,end:Math.min(end,size-1)};
}
async function staticResponse(request,root,pathname) {
  if(!['GET','HEAD'].includes(request.method))return jsonError(405,'此资源只支持读取');
  let name;
  try {name=decodeURIComponent(pathname);}catch{return jsonError(400,'资源路径不合法');}
  if(name.includes('\\') || name.includes('\0') || name.split('/').includes('..'))return jsonError(400,'资源路径不合法');
  if(PAGE.test(name))name='/index.html';
  const file=path.resolve(root,'.'+name);
  try {
    const base=await fsp.realpath(root),real=await fsp.realpath(file);
    const relative=path.relative(base,real);
    if(!relative || relative.startsWith('..') || path.isAbsolute(relative))return jsonError(403,'资源路径超出应用目录');
    const stat=await fsp.stat(real);
    if(!stat.isFile())return jsonError(404,'应用资源不存在');
    let range;
    try{range=byteRange(request.headers.get('range'),stat.size);}catch{return new Response(null,{status:416,headers:{'content-range':`bytes */${stat.size}`}});}
    const headers={'content-type':MIME[path.extname(real).toLowerCase()]||'application/octet-stream','content-length':String(range?range.end-range.start+1:stat.size),'accept-ranges':'bytes','x-content-type-options':'nosniff','content-security-policy':CSP,'cache-control':'no-cache'};
    if(range)headers['content-range']=`bytes ${range.start}-${range.end}/${stat.size}`;
    const body=request.method==='HEAD'||stat.size===0?null:Readable.toWeb(fs.createReadStream(real,range||{}));
    return new Response(body,{status:range?206:200,headers});
  }catch(e){if(['ENOENT','ENOTDIR'].includes(e.code))return jsonError(404,'应用资源不存在');throw e;}
}
async function proxyResponse(request,url,target,fetcher) {
  const route=url.pathname.slice('/api'.length);
  if(!API.test(route) || route.includes('\\'))return jsonError(403,'此接口不在桌面客户端范围内');
  const headers=new Headers(request.headers);
  for(const key of ['host','connection','origin','referer','cookie','proxy-authorization'])headers.delete(key);
  headers.set('accept-encoding','identity');
  const options={method:request.method,headers,redirect:'manual',signal:request.signal};
  if(!['GET','HEAD'].includes(request.method)){options.body=request.body;options.duplex='half';}
  try {
    const response=await fetcher(target+route+url.search,options);
    if(response.status>=300&&response.status<400)return jsonError(502,'本机后端返回了不支持的重定向');
    const out=new Headers(response.headers);
    for(const key of ['set-cookie','connection','transfer-encoding','access-control-allow-origin'])out.delete(key);
    if(out.has('content-encoding')){out.delete('content-encoding');out.delete('content-length');}
    out.set('x-content-type-options','nosniff');out.set('cache-control','no-store');
    return new Response(response.body,{status:response.status,headers:out});
  }catch {return jsonError(503,'无法连接本机后端，请先启动悦享音乐服务后重试');}
}
function createHandler({root,target,fetcher=fetch}) {
  target=gatewayTarget(target);
  return async request=>{
    if(!isAppUrl(request.url))return jsonError(403,'应用来源不受信任');
    if(request.initiatorOrigin && request.initiatorOrigin!==APP_ORIGIN)return jsonError(403,'请求来源不受信任');
    const url=new URL(request.url);
    if(/%(?:2e|2f|5c|00)/i.test(url.pathname))return jsonError(400,'资源路径不合法');
    if(url.pathname.startsWith('/api/'))return proxyResponse(request,url,target,fetcher);
    return staticResponse(request,root,url.pathname);
  };
}
module.exports={APP_ORIGIN,CSP,isAppUrl,gatewayTarget,byteRange,createHandler};
