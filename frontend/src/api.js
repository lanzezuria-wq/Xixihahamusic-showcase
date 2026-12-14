import { reactive } from 'vue';
function restore(storage,key){try{return JSON.parse(storage.getItem(key)||'null');}catch{storage.removeItem(key);return null;}}
export const session=reactive({user:restore(localStorage,'music.session'),notice:''});
export const adminSession=reactive({user:restore(sessionStorage,'music.admin.session')});
export const net=reactive({pending:0});
export function login(user,admin=false){const store=admin?adminSession:session;store.user=user;(admin?sessionStorage:localStorage).setItem(admin?'music.admin.session':'music.session',JSON.stringify(user));}
export function clearSession(admin=false){(admin?adminSession:session).user=null;(admin?sessionStorage:localStorage).removeItem(admin?'music.admin.session':'music.session');window.dispatchEvent(new Event(admin?'music-admin-logout':'music-logout'));}
export function notify(text){session.notice=text;setTimeout(()=>{if(session.notice===text)session.notice='';},5000);}
export const media=p=>p?'/api'+p:'';
function client(admin=false){return async(path,options={})=>{
 net.pending++;
 try{
 const store=admin?adminSession:session,headers={...options.headers};if(store.user?.token)headers.Authorization='Bearer '+store.user.token;
 if(options.body && !(options.body instanceof FormData)){headers['Content-Type']='application/json';options={...options,body:JSON.stringify(options.body)};}
 let res;try{res=await fetch('/api'+path,{...options,headers});}catch{throw new Error('连接失败，请检查服务后重试');}
 if(res.status===401){clearSession(admin);throw new Error('登录已失效，请重新登录');}
 const data=await res.json().catch(()=>null);if(!res.ok||data?.code!==200)throw new Error(data?.msg||'服务暂时不可用，请重试');return data.data;
 }finally{net.pending--;}
};}
export const api=client();export const adminApi=client(true);
export async function privateMedia(id,admin=false){return protectedMedia('/file/preview/'+id,admin);}
export async function protectedMedia(path,admin=false){const token=(admin?adminSession:session).user?.token;if(!token)throw new Error('请先登录');const r=await fetch(media(path),{headers:{Authorization:'Bearer '+token}});if(!r.ok)throw new Error('文件不存在或无权访问');return URL.createObjectURL(await r.blob());}
