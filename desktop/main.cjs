const {app,BrowserWindow,Menu,protocol,session,dialog} = require('electron');
const path = require('node:path');
const {execFile} = require('node:child_process');
const {APP_ORIGIN,createHandler,isAppUrl} = require('./protocol.cjs');

app.setName('悦享音乐');
// 自动化使用隔离目录；正常启动固定使用本客户端的数据目录。
const profileArg=process.argv.find(x=>x.startsWith('--music-profile='));
if(profileArg)app.setPath('userData',path.resolve(profileArg.slice('--music-profile='.length)));
protocol.registerSchemesAsPrivileged([{scheme:'music-dreamer',privileges:{standard:true,secure:true,supportFetchAPI:true,stream:true,corsEnabled:true}}]);
let window;
const locked=app.requestSingleInstanceLock();
if(!locked)app.quit();
function navigate(route='/') {
  if(!window || window.isDestroyed())createWindow(route);
  else {window.loadURL(APP_ORIGIN+route);if(window.isMinimized())window.restore();window.show();}
}
function externalLink(value) {
  try {
    const u=new URL(value);
    if(u.protocol!=='https:' || u.username || u.password)return;
    execFile('/usr/bin/open',['-a','Google Chrome',u.href],error=>{if(error)dialog.showErrorBox('无法打开链接','请确认已安装Google Chrome，再重试。');});
  }catch {}
}
function configureDownloads() {
  session.defaultSession.on('will-download',(_event,item,contents)=>{
    if(!window || contents!==window.webContents || !isAppUrl(item.getURL())){item.cancel();return;}
    const filename=path.basename(item.getFilename()).replace(/[\x00-\x1f]/g,'_');
    item.setSaveDialogOptions({title:'保存音乐文件',defaultPath:path.join(app.getPath('downloads'),filename)});
    item.once('done',(_e,state)=>{if(state!=='completed'&&state!=='cancelled')dialog.showErrorBox('下载失败','文件未完整下载，请检查服务和网络后重试。');});
  });
}
function createWindow(route='/') {
  window=new BrowserWindow({width:1320,height:900,minWidth:860,minHeight:640,icon:path.join(__dirname,'assets/icon.icns'),backgroundColor:'#000000',title:'悦享音乐',show:false,webPreferences:{nodeIntegration:false,contextIsolation:true,sandbox:true,webSecurity:true,backgroundThrottling:false}});
  window.once('ready-to-show',()=>window.show());
  window.on('closed',()=>{window=null;});
  window.webContents.setWindowOpenHandler(({url})=>{externalLink(url);return {action:'deny'};});
  window.webContents.on('will-navigate',(event,url)=>{if(!isAppUrl(url)){event.preventDefault();externalLink(url);}});
  window.loadURL(APP_ORIGIN+route);
}
function menu() {
  Menu.setApplicationMenu(Menu.buildFromTemplate([
    {label:'悦享音乐',submenu:[{role:'about'},{type:'separator'},{label:'回到首页',click:()=>navigate('/')},{label:'管理员登录',click:()=>navigate('/admin/login')},{type:'separator'},{role:'hide'},{role:'hideOthers'},{role:'unhide'},{type:'separator'},{role:'quit'}]},
    {role:'editMenu'},
    {label:'显示',submenu:[{role:'reload'},{role:'resetZoom'},{role:'zoomIn'},{role:'zoomOut'},{type:'separator'},{role:'togglefullscreen'}]},
    {role:'windowMenu'}
  ]));
}
if(locked){
  app.on('second-instance',()=>{if(!window)createWindow();else{if(window.isMinimized())window.restore();window.show();window.focus();}});
  app.whenReady().then(()=>{
    const root=path.join(__dirname,'web');
    protocol.handle('music-dreamer',createHandler({root,target:process.env.DESKTOP_API_TARGET}));
    session.defaultSession.setPermissionRequestHandler((_c,_p,callback)=>callback(false));
    session.defaultSession.setPermissionCheckHandler(()=>false);
    configureDownloads();menu();createWindow();
    app.on('activate',()=>{if(BrowserWindow.getAllWindows().length===0)createWindow();});
  }).catch(error=>{dialog.showErrorBox('悦享音乐启动失败',error.message);app.quit();});
  app.on('window-all-closed',()=>{if(process.platform!=='darwin')app.quit();});
}
