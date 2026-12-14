const fs=require('node:fs');
const path=require('node:path');
const {execFileSync}=require('node:child_process');
const crypto=require('node:crypto');
const root=path.resolve(__dirname,'../..');
function sha(file){return crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex');}
const manifest=JSON.parse(fs.readFileSync(path.join(root,'frontend/src/catalog/mvs.json'),'utf8'));
for(const mv of Object.values(manifest)){
  const source=path.join(root,'frontend/public',mv.src);
  const poster=path.join(root,'frontend/public',mv.poster);
  if(!fs.existsSync(source)||!fs.existsSync(poster)||sha(source)!==mv.sha256||sha(poster)!==mv.posterSha256)
    throw new Error('MV文件缺失或校验失败，请先按MV.md恢复本机媒体，再打包。');
}
execFileSync('npm',['run','build','--prefix',path.join(root,'frontend')],{stdio:'inherit'});
const dest=path.join(root,'desktop/web');
fs.rmSync(dest,{recursive:true,force:true});
fs.cpSync(path.join(root,'frontend/dist'),dest,{recursive:true});
if(!fs.existsSync(path.join(dest,'index.html')))throw new Error('前端生产资源未生成');
console.log('桌面页面资源已准备，不需要Vite开发服务。');
