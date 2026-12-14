const fs=require('node:fs');
const path=require('node:path');
const crypto=require('node:crypto');
const checksums=require('electron/checksums.json');
function localRuntimeZip(){
  const directory=process.env.MUSIC_ELECTRON_ZIP_DIR;
  if(!directory)return undefined;
  const filename=`electron-v${require('electron/package.json').version}-darwin-arm64.zip`;
  const file=path.join(directory,filename);
  if(!fs.existsSync(file)||crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex')!==checksums[filename])
    throw new Error('本地Electron ZIP缺失或SHA-256不符：'+filename);
  return directory;
}
module.exports={
  packagerConfig:{asar:true,electronZipDir:localRuntimeZip(),download:{checksums},icon:'assets/icon.icns',appBundleId:'com.musicdreamer.desktop',appCategoryType:'public.app-category.music',name:'悦享音乐',executableName:'MusicDreamer',prune:true,
    ignore:file=>file!=='' && !/^\/(?:main\.cjs$|protocol\.cjs$|package\.json$|assets(?:\/|$)|web(?:\/|$))/.test(file)},
  makers:[{name:'@electron-forge/maker-zip',platforms:['darwin']}]
};
