import {existsSync,readFileSync,mkdirSync,renameSync,rmSync,lstatSync,readdirSync,copyFileSync,constants} from 'node:fs'
import {join} from 'node:path'
import {networkInterfaces} from 'node:os'
import {randomUUID} from 'node:crypto'
import {isIPv4} from 'node:net'
import {archive,restore,family,names} from '../server/app.mjs'
import {activeFolder} from './home.mjs'
import {interfaces,localAddress,tailAddress,certificate,existingCertificate,safeWrite} from './network.mjs'

export const paths=root=>({data:join(root,'records'),config:join(root,'plan.json'),
    live:join(root,'records','status.json')})

// Only select the home network explicitly confirmed during setup. Rebinding a
// new address on that adapter is allowed inside the original subnet, never on
// a different hotspot or a second tunnel. The OS firewall also requires Private.
export function scan(all=networkInterfaces()){
  const rows=interfaces(all)
  const describe=({name,ip})=>{
    const r=all[name]?.find(x=>x.address===ip)
    return {name,ip,mask:r?.netmask||'255.255.255.255',mac:(r?.mac||'').toLowerCase()}
  }
  return {home:rows.home.map(describe),away:rows.tail.map(describe)}
}
const validName=s=>typeof s==='string' && s.length>0 && s.length<=256 && !/[\x00-\x1f*?[\]]/.test(s)
const number=s=>s.split('.').reduce((v,x)=>v*256+Number(x),0)>>>0
function validMask(s){
  if(!isIPv4(s))return false
  const neg=(~number(s))>>>0
  return neg<=0x00ffffff && (neg & (neg+1))===0
}
export function validatePlan(plan){
  const {home,away}=plan
  if(plan.version!==1 || !validName(home?.name) || !validName(away?.name) ||
    !localAddress(home?.ip) || !validMask(home?.mask) || typeof home?.mac!=='string' ||
    typeof away?.ip!=='string' || !tailAddress(away.ip) || !/tailscale/i.test(away.name))
    throw Error('保存的家庭网络设置不完整。请在家里重新运行 02。')
  return plan
}
export function selectRoutes(plan,found){
  const {home,away}=validatePlan(plan)
  const matches=found.home.filter(n=>n.name===home.name &&
    (!home.mac || home.mac===n.mac) && localAddress(n.ip) &&
    (number(n.ip)&number(home.mask))===(number(home.ip)&number(home.mask)))
  const h=matches.find(n=>n.ip===home.ip) || (matches.length===1 ? matches[0]:null)
  const a=found.away.find(n=>n.name===away.name && n.ip===away.ip)
  return {home:h?.ip||null,away:a?.ip||null}
}
function realFile(file,directory=false){
  const s=lstatSync(file)
  if(s.isSymbolicLink() || (directory?!s.isDirectory():!s.isFile()))
    throw Error('发现链接或异常路径。请保留原文件，先检查家庭目录。')
}
function credentials(folder){
  for(const name of ['family.json','dami.sqlite'])realFile(join(folder,name))
  const auth=family(folder)
  if(typeof auth.id!=='string' || !auth.id || !Object.keys(names).every(k=>/^[A-Za-z0-9_-]{43}$/.test(auth.tokens?.[k])))
    throw Error('家庭身份资料异常，请先核对电脑备份。')
  return auth
}
export function stored(root){
  const {data}=paths(root)
  for(const f of [root,data])realFile(f,true)
  for(const f of ['active.txt','created.txt'])realFile(join(data,f))
  const dir=activeFolder(data)
  realFile(dir,true)
  return {dir,auth:credentials(dir)}
}
export function readPlan(root){
  const {config}=paths(root)
  realFile(config)
  return validatePlan(JSON.parse(readFileSync(config,'utf8')))
}
function previous(local){
  if(!existsSync(local))return null
  realFile(local,true)
  const entries=readdirSync(local)
  if(entries.includes('moved-to-service.txt'))throw Error('曾使用开机服务。未找到服务数据，请先找回备份，不能重新建家庭。')
  if(!entries.includes('active.txt') && entries.some(n=>n.startsWith('recovered-')))
    throw Error('原电脑曾恢复过记录，当前目录指示缺失。请先核实最新家庭备份。')
  if(!entries.some(n=>['first','active.txt','created.txt'].includes(n)||n.startsWith('recovered-')))return null
  const from=activeFolder(local)
  realFile(from,true)
  credentials(from)
  return from
}
function carryCertificate(from,to,ip){
  const name='link-'+ip+'.json'
  if(!existsSync(join(from,name)))return
  realFile(join(from,name))
  existingCertificate(from,ip)
  copyFileSync(join(from,name),join(to,name),constants.COPYFILE_EXCL)
}

// Only the elevated installer can initialize storage. The service never takes
// this path. Use a consistent SQLite snapshot and preserve the old tokens,
// epoch and pinned IP certificates. Never overwrite the old user's directory.
export async function configure(root,local,plan,allowNew=false){
  validatePlan(plan)
  const {data,config}=paths(root)
  realFile(root,true)
  realFile(data,true)
  let outcome='existing'
  if(!existsSync(join(data,'active.txt'))){
    if(!allowNew || existsSync(config) || readdirSync(data).length)
      throw Error('原开机版数据不完整，已停止安装。请核对记录或用 04 恢复电脑备份。')
    const from=previous(local)
    const temp=join(data,'preparing-'+randomUUID())
    mkdirSync(temp,{mode:0o700})
    try {
      if(from){
        restore(temp,archive(from),{migration:true})
        for(const ip of [plan.home.ip,plan.away.ip])carryCertificate(from,temp,ip)
        outcome='migrated'
      }else{
        family(temp)
        outcome='new'
      }
      credentials(temp)
      await certificate(temp,plan.home.ip)
      await certificate(temp,plan.away.ip)
      renameSync(temp,join(data,'first'))
      safeWrite(join(data,'created.txt'),'1')
      safeWrite(join(data,'active.txt'),'first')
    }finally {rmSync(temp,{force:true,recursive:true,maxRetries:3})}
  }
  const {dir,auth}=stored(root)
  // When re-installing, the machine copy always wins. An older snapshot in
  // the user's directory must never roll back a more recent family.
  if(!existsSync(join(local,'moved-to-service.txt'))){
    const from=previous(local)
    if(from && credentials(from).id!==auth.id)throw Error('电脑和个人目录属于两个家庭，请先核对，未合并。')
  }
  await certificate(dir,plan.home.ip)
  await certificate(dir,plan.away.ip)
  mkdirSync(local,{recursive:true,mode:0o700})
  safeWrite(join(local,'moved-to-service.txt'),'SproutSampleSync\n')
  safeWrite(config,JSON.stringify(plan))
  return outcome
}
