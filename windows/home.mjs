import {archive,restore,family,names} from '../server/app.mjs'
import {readSecret,openArchive,lockArchive} from '../server/backup.mjs'
import {interfaces,startHome,cards,serveCards,listen,safeWrite,port} from './network.mjs'
import {existsSync,readFileSync,mkdirSync,rmSync,mkdtempSync,statSync} from 'node:fs'
import {resolve,join,isAbsolute} from 'node:path'
import {pathToFileURL} from 'node:url'
import {randomUUID} from 'node:crypto'
import {createInterface} from 'node:readline/promises'
import {spawn} from 'node:child_process'
import {createServer} from 'node:net'
import {tmpdir} from 'node:os'

const ask=async message=>{
  const input=createInterface({input:process.stdin,output:process.stdout,historySize:0})
  try{return (await input.question(message)).trim()}
  finally{input.close()}
}
const timestamp=()=>new Date().toISOString().replace(/[:.]/g,'-')
export function activeFolder(root,create=false){
  const pointer=join(root,'active.txt')
  const name=existsSync(pointer)?readFileSync(pointer,'utf8').trim():'first'
  if(!/^(first|recovered-[0-9a-f-]{36})$/.test(name))throw Error('当前家庭目录指示异常。请保留原件，先核实备份。')
  const folder=join(root,name)
  const key=existsSync(join(folder,'family.json')),db=existsSync(join(folder,'dami.sqlite'))
  if(key!==db || (!key && (existsSync(pointer) || existsSync(join(root,'created.txt')))))
    throw Error('家庭数据不完整。不要重新建家庭，请先用备份恢复。')
  if(!key && !create)throw Error('还没有家庭数据，请先开启一次家庭同步。')
  return folder
}

export function backup(root,phrase,outputRoot=root){
  const raw=archive(activeFolder(root))
  const data=lockArchive(raw,phrase)
  // Check the encrypted file data before announcing completion.
  if(openArchive(data,phrase)!==raw)throw Error('备份校验失败。请保留电脑和手机上的数据。')
  const folder=join(outputRoot,'backups')
  mkdirSync(folder,{mode:0o700,recursive:true})
  const path=join(folder,'小芽家庭-'+timestamp()+'-'+randomUUID().slice(0,6)+'.dami')
  safeWrite(path,data)
  if(readFileSync(path,'utf8')!==data)throw Error('写入失败，请检查电脑的可用空间。')
  return path
}
export function recover(root,source,phrase,{legacy=false}={}){
  if(!isAbsolute(source) || !statSync(source).isFile())throw Error('请选择完整的电脑备份路径。')
  const text=readFileSync(source,'utf8')
  const raw=legacy && JSON.parse(text).version===1?text:openArchive(text,phrase)
  const name='recovered-'+randomUUID()
  const folder=join(root,name)
  restore(folder,raw)
  safeWrite(join(root,'active.txt'),name)
  return folder
}

export function launchLink(url){
  if(process.platform!=='win32')return
  const explorer=join(process.env.SystemRoot||'C:\\Windows','explorer.exe')
  const child=spawn(explorer,[url],{detached:true,windowsHide:true,stdio:'ignore'})
  child.once('error',()=>console.log('请复制窗口里的短时地址，粘贴到本机浏览器。'))
  child.unref()
}
export async function mutex(){
  const lock=createServer(sock=>sock.destroy())
  try {await listen(lock,'127.0.0.1',18434)}
  catch {throw Error('家庭同步窗口可能已经打开。请回到原窗口看家庭码，或关闭原窗口再试。')}
  return lock
}

async function run(root,dual){
  const {home,tail}=interfaces()
  if(!home.length)throw Error('还没找到家庭网络，请连接家里 Wi-Fi 或网线，等联网后再开。')
  if(dual && tail.length!==1)throw Error('请先打开并连接电脑的 Tailscale，再开 02。今天只在家用可打开 01。')
  let index=0
  if(home.length>1){
    console.log('检测到多个地址。请选择和家人手机连在一起的 Wi-Fi 或网线。')
    home.forEach(({name,ip},i)=>console.log(i+1,'  ',name,'  ',ip))
    index=Number(await ask('输入序号，按回车  '))-1
    if(!Number.isInteger(index) || !home[index]) throw Error('未选择家庭地址，请重新开启。')
  }
  const homeIP=home[index].ip
  const tailIP=dual?tail[0].ip:undefined
  const folder=activeFolder(root,true)
  const service=await startHome(folder,homeIP,tailIP)
  safeWrite(join(root,'created.txt'),'1')
  let portal
  const show=async()=>{
    if(portal)portal.close()
    portal=await serveCards(await cards(service.auth,service.home,service.away))
    console.log('家庭码只在这台电脑上看。浏览器未打开时，可复制以下地址，10 分钟内有效。')
    console.log(portal.url)
    launchLink(portal.url)
  }
  console.log('家庭同步已开启。请保持这个窗口开着，可以最小化。')
  console.log('家里地址  '+homeIP+'    端口  '+port)
  if(tailIP)console.log('外出地址  '+tailIP+'    请让手机开 Tailscale，并在断开 Wi-Fi 后试一次同步。')
  console.log('若防火墙提示，请只在信任的家庭专用网络允许。不要开放路由器公网端口。')
  console.log('数据目录  '+folder)
  await show()
  console.log('\n输入 R 再回车可重开码页，输入 Q 再回车可关闭服务。')
  const input=createInterface({input:process.stdin,output:process.stdout,historySize:0})
  const timer=setInterval(()=>{
    const n=interfaces()
    if(!n.home.some(item=>item.ip===homeIP))console.log('当前家庭地址有变，请连回原 Wi-Fi，或重启同步窗口再看新码。')
    if(tailIP && !n.tail.some(item=>item.ip===tailIP))console.log('外出连接已断开，请检查 Tailscale。家里仍可同步。')
  },120000)
  try {
    for await(const command of input){
      const cmd=command.trim().toUpperCase()
      if(cmd==='R')await show()
      if(cmd==='Q')break
    }
  }finally{clearInterval(timer);input.close();portal?.close();service.close()}
}

async function selfTest(){
  const root=mkdtempSync(join(tmpdir(),'dami-check-'))
  let service,portal
  try{
    service=await startHome(root,'127.0.0.1',null,0)
    const html=await cards(service.auth,service.home)
    portal=await serveCards(html)
    if((html.match(/data:image\/png/g)||[]).length!==5)throw Error('家庭码生成失败。')
    const temp=randomUUID()
    const checked=openArchive(lockArchive(archive(root),temp),temp)
    const replica=join(root,'copy')
    restore(replica,checked)
    if(family(replica).id!==service.auth.id || !family(replica).epoch)throw Error('备份自检失败。')
    console.log('程序自检通过。没有读取家人记录，实际后台和网络请用 07 检查。')
  }finally{
    portal?.close()
    if(service){
      const stopped=Promise.all(service.servers.map(s=>new Promise(r=>s.once('close',r))))
      service.close();await stopped
    }
    rmSync(root,{force:true,recursive:true,maxRetries:5})
  }
}

export async function main(cmd,managedRoot,personalRoot){
  if(cmd==='check')return selfTest()
  if(process.platform!=='win32' || !process.env.LOCALAPPDATA) throw Error('请在 Windows 电脑解压整包后，双击编号文件。')
  const local=personalRoot || join(process.env.LOCALAPPDATA,'SproutSample')
  const root=managedRoot || local
  if(!managedRoot && ((process.env.ProgramFiles && existsSync(join(process.env.ProgramFiles,'SproutSampleSync','managed.txt'))) ||
     existsSync(join(local,'moved-to-service.txt'))))
    throw Error('这台电脑已使用开机版。请用 07 查看状态或 02 恢复开机服务。')
  if(managedRoot && !['backup','rotate','restore'].includes(cmd))throw Error('请使用开机版管理工具。')
  mkdirSync(root,{recursive:true,mode:0o700})
  if(cmd==='backup'){
    activeFolder(root)
    const path=backup(root,await readSecret(true),local)
    console.log('备份已加密并校验。请另存到可信的移动硬盘，备份与口令分开保管。\n'+path)
    return
  }
  const lock=await mutex()
  try{
    if(cmd==='start' || cmd==='dual') return await run(root,cmd==='dual')
    if(cmd==='restore'){
      console.log('请先备份当前记录。恢复会使用新目录，保留旧目录，并更换五个家庭码。')
      console.log('仅恢复自家电脑导出的文件。恢复后要给家人重新扫码，逐台核对。')
      if(await ask('确认恢复请输入 RESTORE 再按回车  ')!=='RESTORE')return
      const file=(await ask('请把电脑备份文件拖到这里，再按回车  ')).replace(/^"(.*)"$/,'$1')
      if(!isAbsolute(file) || !existsSync(file))throw Error('找不到备份文件，请核对路径。')
      const legacy=JSON.parse(readFileSync(file,'utf8')).version===1
      if(legacy && await ask('这是旧版未加密备份。确认来自自己电脑请输 V1  ')!=='V1')return
      const folder=recover(root,file,legacy?'':await readSecret(false),{legacy})
      console.log('已恢复到  '+folder+(managedRoot?'\n请用 07 展示新码，让每个人重新扫码核对。':'\n打开 01 或安装 02，让每个人重新扫码核对。'))
      return
    }
    if(cmd==='rotate'){
      const dir=activeFolder(root)
      const roles=Object.keys(names)
      roles.forEach((role,i)=>console.log(i+1,'  ',names[role]))
      const role=roles[Number(await ask('只更换一人的家庭码。请输入序号  '))-1]
      if(!role || await ask('确认更换'+names[role]+'的码，请输入 YES  ')!=='YES')return
      family(dir,role)
      console.log('已换码。'+(managedRoot?'用 07 展示新码，':'重新打开 01，')+'让'+names[role]+'重连即可。')
      return
    }
    throw Error('请双击带编号的启动文件。')
  }finally{lock.close()}
}
if(process.argv[1] && pathToFileURL(resolve(process.argv[1])).href===import.meta.url){
  main(process.argv[2]).catch(error=>{
    const help={EADDRINUSE:'端口被占用，请检查是否已启动家庭同步。',EADDRNOTAVAIL:'电脑地址有变，请检查网络后再开。',EACCES:'没有目录权限，请使用自己的 Windows 账号。',ENOSPC:'电脑空间不足，请保留旧记录。',ENOENT:'找不到文件。请先解压整个文件夹，别只复制启动文件。'}
    console.error('未完成。'+(help[error.code] || (error.name==='Error' && /[\u4e00-\u9fa5]/.test(error.message) ? error.message : '请检查是否完整解压、文件和口令是否正确，先保留原有数据。')))
    process.exit(1)
  })
}
