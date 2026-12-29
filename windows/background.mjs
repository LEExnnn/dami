import {readFileSync,existsSync} from 'node:fs'
import {join,isAbsolute,resolve} from 'node:path'
import {pathToFileURL} from 'node:url'
import {get} from 'node:https'
import {createInterface} from 'node:readline'
import {randomUUID} from 'node:crypto'
import {createApp} from '../server/app.mjs'
import {scan,selectRoutes,paths,configure,readPlan,stored} from './service-data.mjs'
import {certificate,existingCertificate,cards,serveCards,listen,safeWrite,port} from './network.mjs'
import {main as manage,mutex,launchLink} from './home.mjs'

const stopServer=server=>new Promise(resolve=>{
  server.close(()=>resolve())
  server.closeAllConnections()
})
function problem(e){
  return ['EADDRINUSE','EACCES','ENOSPC','EADDRNOTAVAIL','EPERM'].includes(e?.code) ? e.code:'CHECK'
}

export async function openSite(dir,ip,portNumber=port){
  const tls=await certificate(dir,ip)
  const server=createApp(dir,{cert:tls.cert,key:tls.key})
  try {await listen(server,ip,portNumber)}
  catch(e){await stopServer(server);throw e}
  const s={ip,port:server.address().port,pin:tls.pin,expires:tls.expires,broken:false,close:()=>stopServer(server)}
  server.on('error',()=>{s.broken=true})
  server.on('close',()=>{s.broken=true})
  return s
}

// The two listeners share only SQLite data and the family identity. A late or
// unavailable adapter never takes down the other one. Reconcile sequentially.
export function listeners(dir,open=openSite){
  const active=new Map()
  async function drop(name){
    const site=active.get(name)
    active.delete(name)
    if(site)await site.close()
  }
  return {
    async update(addresses){
      const state={}
      for(const name of ['home','away']){
        const ip=addresses[name]
        const old=active.get(name)
        if(old && (old.ip!==ip || old.broken || old.expires<=Date.now()+86400000))await drop(name)
        if(!ip){state[name]={status:'WAIT'};continue}
        try{
          if(!active.has(name))active.set(name,await open(dir,ip))
          const site=active.get(name)
          state[name]={ip,status:'OK',pin:site.pin,expires:site.expires}
        }catch(e){state[name]={ip,status:problem(e)}}
      }
      return state
    },
    async close(){await Promise.all([...active.keys()].map(drop))}
  }
}
const sleep=ms=>new Promise(r=>setTimeout(r,ms))
const closed=()=>({home:{status:'STOP'},away:{status:'STOP'}})

export async function runWorker(root,{input=process.stdin,pulse=()=>process.stdout.write('ALIVE\n'),
  interval=10000,networks=scan,open=openSite,lock=mutex}={}){
  const guard=await lock()
  let sites,timer,wake,stopping=false
  const {live}=paths(root)
  const id=randomUUID(),started=Date.now()
  let lastWrite=0,last=''
  function publish(routes){
    const json=JSON.stringify(routes)
    const now=Date.now()
    if(last!==json || now-lastWrite>=60000 || now<lastWrite){
      safeWrite(live,JSON.stringify({id,started,updated:now,...routes}))
      last=json;lastWrite=now
    }
    if(!stopping)pulse()
  }
  const stop=()=>{stopping=true;wake?.()}
  const data=chunk=>{if(String(chunk).includes('Q'))stop()}
  input.on('data',data).on('end',stop).on('error',stop)
  try{
    const plan=readPlan(root)
    const {dir}=stored(root)
    sites=listeners(dir,open)
    while(!stopping){
      let found
      try{found=networks()}catch{found={home:[],away:[]}}
      const routes=selectRoutes(plan,found)
      // Never initialize a replacement family during a NIC rebind.
      if(stored(root).dir!==dir)throw Error('家庭目录已改变，需要重新打开服务。')
      const state=await sites.update(routes)
      if(stopping)break
      publish(state)
      await new Promise(done=>{wake=done;timer=setTimeout(done,interval)})
      clearTimeout(timer);wake=undefined
    }
  }finally{
    stopping=true
    clearTimeout(timer)
    input.off('data',data).off('end',stop).off('error',stop)
    input.pause()
    if(sites){
      await sites.close()
      try{publish(closed())}catch{}
    }
    await new Promise(done=>guard.close(done))
  }
}
export function probe(tls,portNumber=port,timeout=2500){
  return new Promise((resolve,reject)=>{
    const req=get({host:tls.ip,port:portNumber,path:'/health',ca:tls.cert,agent:false,rejectUnauthorized:true},res=>{
      res.resume()
      if(res.statusCode===200 && res.socket.authorized)resolve(true)
      else reject(Error('该线路还没准备好。'))
    })
    req.setTimeout(timeout,()=>req.destroy(Error('连接超时。')))
    req.on('error',reject)
  })
}
export async function verifyLive(root,check=probe){
  const {live}=paths(root)
  const {dir,auth}=stored(root)
  const plan=readPlan(root)
  const status=JSON.parse(readFileSync(live,'utf8'))
  if(!Number.isFinite(status.updated)||Math.abs(Date.now()-status.updated)>120000)
    throw Error('后台状态已过期，请用 08 重启服务或用 02 修复。')
  const details={auth,plan,status}
  for(const name of ['home','away']){
    const row=status[name]
    if(row?.status!=='OK') continue
    try{
      const tls=existingCertificate(dir,row.ip)
      if(tls.pin!==row.pin || !await check(tls))throw Error('证书或状态已变化。')
      details[name]=tls
    }catch{row.status='PROBE'}
  }
  return details
}
const reasons={WAIT:'等待连接',STOP:'已停止',EADDRINUSE:'8433 端口已占用',EADDRNOTAVAIL:'地址尚未就绪',
  EACCES:'没有权限',EPERM:'没有权限',ENOSPC:'电脑空间不足',PROBE:'本机检测未通过',CHECK:'请检查数据和网络'}
async function show(root,wait){
  let result
  const end=Date.now()+(wait?22000:2500)
  do{
    try{
      result=await verifyLive(root)
      if(result.home && result.away)break
    }catch(e){
      if(e.code!=='ENOENT')throw e
    }
    await sleep(550)
  }while(Date.now()<end)
  if(!result)throw Error('暂时没读到后台状态，稍后用 07 再看。')
  const {status,home,away,plan,auth}=result
  if(Number.isFinite(status.started))console.log('本次后台开始于　'+new Date(status.started).toLocaleString('zh-CN',{hour12:false}))
  for(const [name,label] of [['home','家里 Wi-Fi'],['away','外出连接']]){
    const site=result[name]
    console.log(label+'　'+(site?'本机检测通过　'+site.ip:reasons[status[name]?.status]||'请检查网络'))
    if(site && site.expires<Date.now()+14*86400000)console.log('证书快到期了。请运行 02 更新，然后用 07 让家人重新扫码。')
  }
  if(!home || !away){
    console.log('已通的线路可以照常同步。后台每 10 秒检查一次。两条线路都就绪时才显示双地址家庭码。')
    console.log('请检查家庭 Wi-Fi 和 Tailscale 登录，等一会再开 07。换了网络或 Tailscale 地址请重跑 02。')
    return
  }
  if(home.ip!==plan.home.ip)console.log('家里地址有变。请给各台手机重新扫码，并考虑在路由器保留此地址。')
  console.log('请用手机关闭 Wi-Fi，在有流量和 Tailscale 时点一次「立即同步」。')
  const portal=await serveCards(await cards(auth,home,away,true))
  console.log('浏览器未打开时，将下面的临时地址复制到这台电脑的浏览器。请勿外发。\n'+portal.url)
  launchLink(portal.url)
  console.log('扫码后请关闭网页，按回车结束展示。关闭本窗口不会停止后台服务。')
  const rl=createInterface({input:process.stdin,terminal:false})
  await new Promise(ok=>{
    const finish=()=>{clearTimeout(timer);ok()}
    const timer=setTimeout(finish,600000)
    rl.once('line',finish);rl.once('close',finish)
  })
  rl.close();portal.close()
}
export async function main([cmd,root,local,h,a,mode]){
  if(cmd==='scan'){console.log(JSON.stringify(scan()));return}
  if(!root || !isAbsolute(root))throw Error('请通过带编号的管理工具打开。')
  if(cmd==='serve')return runWorker(root)
  if(cmd==='show' || cmd==='welcome')return show(root,cmd==='welcome')
  if(!local || !isAbsolute(local))throw Error('请登录原来的 Windows 账户。')
  if(cmd==='configure'){
    const lock=await mutex()
    try{
      const {home,away}=scan()
      const plan={version:1,home:home.find(n=>n.ip===h),away:away.find(n=>n.ip===a)}
      const kind=await configure(root,local,plan,mode==='first')
      console.log({existing:'沿用电脑上已有的开机版记录。',migrated:'已复制原家庭和记录，个人目录中的旧原件已保留。',new:'已建立这台电脑的第一份家庭记录。'}[kind])
    }finally{lock.close()}
    return
  }
  const {data}=paths(root)
  if(cmd!=='restore')stored(root)
  if(cmd==='restore'){
    // Recovery is a separately confirmed operation. It must also work if
    // the old database or its pointer is no longer readable.
    await manage(cmd,data,local)
    if(existsSync(join(data,'active.txt')) && !existsSync(join(data,'created.txt')))
      safeWrite(join(data,'created.txt'),'1')
    return
  }
  return manage(cmd,data,local)
}
if(process.argv[1] && pathToFileURL(resolve(process.argv[1])).href===import.meta.url){
  main(process.argv.slice(2)).then(()=>process.exit(0),e=>{
    if(process.argv[2]!=='serve'){
      const msg={ENOENT:'缺少原有的家庭数据或控制文件。请先保留原件，核对备份。',EADDRINUSE:'请关闭旧版同步窗口。',EACCES:'目录访问失败，请使用原来的 Windows 管理员账户。',ENOSPC:'电脑空间不足。'}
      console.error('未完成。'+(msg[e?.code]||(/[\u4e00-\u9fa5]/.test(e?.message)?e.message:'请核对网络、家庭目录或备份口令。')))
    }
    process.exit(1)
  })
}
