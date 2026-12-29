import test from 'node:test'
import assert from 'node:assert/strict'
import {join} from 'node:path'
import {mkdtempSync,mkdirSync,readFileSync,writeFileSync,rmSync,existsSync,unlinkSync} from 'node:fs'
import {tmpdir} from 'node:os'
import {PassThrough} from 'node:stream'
import {randomUUID} from 'node:crypto'
import {request} from 'node:https'
import {family,openStore} from '../server/app.mjs'
import {certificate,cards,existingCertificate,safeWrite} from './network.mjs'
import {activeFolder,backup,recover} from './home.mjs'
import {paths,readPlan,scan,selectRoutes,configure,stored} from './service-data.mjs'
import {listeners,runWorker,openSite,probe,verifyLive} from './background.mjs'

function env(t){
  const base=mkdtempSync(join(tmpdir(),'dami-service-家庭-'))
  const root=join(base,'system'),local=join(base,'user')
  const {data,live,config}=paths(root)
  mkdirSync(data,{recursive:true})
  t.after(()=>rmSync(base,{recursive:true,force:true,maxRetries:4}))
  return {root,local,data,live,config}
}
const homeIp='192.168.42.24',tailIp='100.88.50.99'
const net=(address,mac='11:00:22:00:33:00')=>({address,mac,netmask:'255.255.255.0',internal:false})
const both=scan({'无线局域网':[net(homeIp)],'Tailscale':[net(tailIp)]})
const plan={version:1,home:both.home[0],away:both.away[0]}
const record=()=>({id:'2025-02-13.first',kind:'first',day:'2025-02-13',minute:540,rev:0,
  state:'done',amount:129,detail:'',note:'DEMO-NO-LOG',deleted:false,op:randomUUID()})
function readItems(dir,insert=false){
  const db=openStore(join(dir,'dami.sqlite'))
  try{return db.sync({cursor:0,changes:insert?[record()]:[]},insert?'caretwo':'viewer').items}
  finally{db.close()}
}
const offline={home:[],away:[]}
const noLinks={home:null,away:null}
const routes={home:homeIp,away:tailIp}
test('boot network choice rejects unknown adapters, changed tunnel, carrier LAN and different subnet',()=>{
  assert.deepEqual(selectRoutes(plan,both),routes)
  assert.deepEqual(selectRoutes(plan,offline),noLinks)
  assert.deepEqual(selectRoutes(plan,scan({'无线局域网':[net('192.168.43.24')],Tailscale:[net('100.88.50.98')]})),noLinks)
  assert.deepEqual(selectRoutes(plan,scan({'无线局域网':[net('192.168.42.56')],Tailscale:[net(tailIp)]})),{home:'192.168.42.56',away:tailIp})
  assert.deepEqual(selectRoutes(plan,scan({'无线局域网':[net(homeIp,'AA')],LTE:[net(tailIp)]})),noLinks)
  for(const fields of [{mask:'0.0.0.0'},{mask:'255.0.1.0'},{ip:'0.0.0.0'},{name:'*'},{name:'WAN[0]'}])
    assert.throws(()=>selectRoutes({...plan,home:{...plan.home,...fields}},both))
})
test('a fresh setup starts one family and repeated repairs preserve credentials and every entry',async t=>{
  const {root,local}=env(t)
  await assert.rejects(configure(root,local,plan,false))
  assert.equal(await configure(root,local,plan,true),'new')
  const origin=stored(root)
  readItems(origin.dir,true)
  assert.equal(await configure(root,local,plan,false),'existing')
  assert.equal(await configure(root,local,plan,true),'existing')
  assert.deepEqual(readPlan(root),plan)
  assert.deepEqual(stored(root),origin)
  assert.equal(readItems(origin.dir)[0].amount,129)
})
test('manual to automatic migration preserves current snapshot, five codes, TLS pins and original files',async t=>{
  const {root,local,config}=env(t)
  const old=activeFolder(local,true),auth=family(old)
  safeWrite(join(local,'created.txt'),'1')
  const localLink=await certificate(old,homeIp),awayLink=await certificate(old,tailIp)
  readItems(old,true)
  assert.equal(await configure(root,local,plan,true),'migrated')
  const {dir,auth:current}=stored(root)
  assert.deepEqual(auth,current)
  assert.equal(existingCertificate(dir,homeIp).pin,localLink.pin)
  assert.equal(existingCertificate(dir,tailIp).pin,awayLink.pin)
  assert.notEqual(dir,old)
  assert.deepEqual(readItems(old),readItems(dir))
  const html=await cards(auth,localLink,awayLink,true)
  assert.match(html,/开机版在后台/)
  assert.equal((html.match(/DM2\|/g)||[]).length,5)
  const changed=family(dir,'careone')
  await configure(root,local,plan,true)
  assert.equal(stored(root).auth.tokens.careone,changed.tokens.careone)
  assert.equal(family(old).tokens.careone,auth.tokens.careone)
  assert.ok(!readFileSync(config,'utf8').includes(auth.tokens.careone))
})
test('incomplete old or installed data can never silently create an empty household',async t=>{
  for(const file of ['dami.sqlite','family.json','active.txt','created.txt']){
    const {root,local,data}=env(t)
    await configure(root,local,plan,true)
    const {dir}=stored(root)
    const p=join(file.endsWith('txt')?data:dir,file)
    unlinkSync(p)
    assert.throws(()=>stored(root))
    await assert.rejects(configure(root,local,plan,true))
    assert.equal(existsSync(p),false)
  }
  const {root,local,config}=env(t)
  const old=activeFolder(local,true)
  family(old);unlinkSync(join(old,'dami.sqlite'))
  await assert.rejects(configure(root,local,plan,true))
  assert.equal(existsSync(config),false)
})
test('network states are independent, a busy port and a broken listener recover without duplicate starts',async()=>{
  let attempts=[],closed=[],busy=true,live
  const controller=listeners('.',async(dir,ip)=>{
    attempts.push(ip)
    if(ip===tailIp && busy)throw Object.assign(Error('busy'),{code:'EADDRINUSE'})
    const site={ip,pin:'synthetic',expires:Date.now()+2*86400000,async close(){closed.push(ip)}}
    if(ip===tailIp)live=site
    return site
  })
  assert.equal((await controller.update(noLinks)).home.status,'WAIT')
  const first=await controller.update(routes)
  assert.equal(first.home.status,'OK');assert.equal(first.away.status,'EADDRINUSE')
  busy=false
  assert.equal((await controller.update(routes)).away.status,'OK')
  await controller.update(routes)
  assert.deepEqual(attempts,[homeIp,tailIp,tailIp])
  live.broken=true
  await controller.update(routes)
  assert.deepEqual(closed,[tailIp])
  await controller.update({...routes,home:null})
  assert.deepEqual(closed,[tailIp,homeIp])
  await controller.update(routes)
  await controller.close()
  assert.equal(attempts.length,5)
  assert.equal(closed.length,4)
})
test('real boot worker waits without networking, starts each route, drops stale IP, shuts down quietly and can reboot',async t=>{
  const {root,local,live}=env(t)
  await configure(root,local,plan,true)
  const {auth}=stored(root)
  let openings=0,closings=0
  const open=async(dir,ip)=>{
    openings++
    return {ip,expires:Date.now()+864000000,pin:existingCertificate(dir,ip).pin,
      async close(){closings++}}
  }
  for(let boot=0;boot<2;boot++){
    const input=new PassThrough()
    const published=[]
    const scans=[()=>{throw Error('not ready')},()=>({...both,away:[]}),()=>both,()=>({...both,home:[]}),()=>both]
    let last
    const pulse=()=>{
      const row=JSON.parse(readFileSync(live,'utf8'))
      if(last)assert.equal(last,row.id)
      last=row.id
      published.push([row.home.status,row.away.status])
      if(scans.length===0)setImmediate(()=>input.end(boot?'':'Q\n'))
    }
    await runWorker(root,{input,pulse,open,networks:()=>scans.shift()(),interval:20})
    assert.deepEqual(published,[['WAIT','WAIT'],['OK','WAIT'],['OK','OK'],['WAIT','OK'],['OK','OK']])
    const s=readFileSync(live,'utf8')
    assert.equal(JSON.parse(s).home.status,'STOP')
    assert.ok(!s.includes(auth.tokens.careone) && !s.includes('PRIVATE KEY'))
  }
  assert.equal(openings,6);assert.equal(closings,6)
})
test('a real HTTPS listener can stop and start again, same pinned cert and same records',async t=>{
  const {root,local,live,data}=env(t)
  await configure(root,local,plan,true)
  const {dir,auth}=stored(root)
  let previousPin,port
  for(let boot=0;boot<2;boot++){
    const site=await openSite(dir,'127.0.0.1',port||0)
    port=site.port
    try{
      if(previousPin)assert.equal(site.pin,previousPin)
      previousPin=site.pin
      const tls=existingCertificate(dir,'127.0.0.1')
      assert.equal(await probe(tls,port),true)
      const row={updated:Date.now(),home:{ip:'127.0.0.1',pin:site.pin,status:'OK'},away:{status:'WAIT'}}
      safeWrite(live,JSON.stringify(row))
      assert.ok((await verifyLive(root,tls=>probe(tls,port))).home)
      row.home.pin='bad';safeWrite(live,JSON.stringify(row))
      assert.equal((await verifyLive(root,tls=>probe(tls,port))).home,undefined)
      row.updated-=200000;safeWrite(live,JSON.stringify(row))
      await assert.rejects(verifyLive(root))
      const body=JSON.stringify({family:auth.id,cursor:0,changes:boot?[]:[record()]})
      const res=await new Promise((ok,fail)=>{
        const req=request({host:'127.0.0.1',port,agent:false,method:'POST',path:'/v1/sync',ca:tls.cert,
          headers:{'Content-Type':'application/json',Authorization:'Bearer '+(boot?auth.tokens.viewer:auth.tokens.caretwo)}},r=>{
          const chunks=[]
          r.on('data',b=>chunks.push(b))
          r.on('end',()=>ok(JSON.parse(Buffer.concat(chunks).toString())))
        })
        req.on('error',fail);req.end(body)
      })
      assert.equal(res.items.length,1)
      assert.equal(res.items[0].amount,129)
      if(!boot){
        const pass=randomUUID()
        const file=backup(data,pass,local)
        assert.ok(!readFileSync(file,'utf8').includes('DEMO-NO-LOG'))
        assert.ok(file.startsWith(local))
      }
    }finally{await site.close()}
  }
  const pass=randomUUID()
  const path=backup(data,pass,local)
  await assert.rejects(async()=>recover(data,path,randomUUID()))
  assert.deepEqual(stored(root).auth,auth)
  recover(data,path,pass)
  const restored=stored(root)
  assert.notEqual(restored.dir,dir)
  assert.notEqual(restored.auth.tokens.caretwo,auth.tokens.caretwo)
  assert.equal(readItems(restored.dir).length,1)
})

test('old restored folder without its current pointer blocks copying a stale first folder',async t=>{
  const {root,local,config}=env(t)
  family(activeFolder(local,true))
  const secret=randomUUID()
  recover(local,backup(local,secret),secret)
  unlinkSync(join(local,'active.txt'))
  await assert.rejects(configure(root,local,plan,true),/当前目录指示缺失/)
  assert.equal(existsSync(config),false)
})

test('service worker does not open a listener if storage is lost',async t=>{
  const {root,local}=env(t)
  await configure(root,local,plan,true)
  const db=join(stored(root).dir,'dami.sqlite')
  unlinkSync(db)
  let opened=0
  await assert.rejects(runWorker(root,{input:new PassThrough(),pulse:()=>{},networks:()=>both,open:()=>{opened++}}))
  assert.equal(opened,0)
  assert.equal(existsSync(db),false)
})
