import test from 'node:test'
import assert from 'node:assert/strict'
import {request} from 'node:https'
import {mkdtempSync,rmSync,readFileSync,existsSync} from 'node:fs'
import {tmpdir} from 'node:os'
import {join} from 'node:path'
import {randomUUID} from 'node:crypto'
import {interfaces,localAddress,tailAddress,invitation,startHome,certificate,cards,serveCards,safeWrite} from './network.mjs'
import {activeFolder,backup,recover} from './home.mjs'
import {family,openStore} from '../server/app.mjs'

function workspace(t){
  const path=mkdtempSync(join(tmpdir(),'dami-家庭-'))
  t.after(()=>rmSync(path,{force:true,recursive:true,maxRetries:3}))
  return path
}
async function start(t){
  const root=mkdtempSync(join(tmpdir(),'dami-家庭-'))
  let service
  t.after(async()=>{
    // Windows locks live SQLite files. Close the server and database first.
    if(service){
      const closed=service.servers.map(s=>new Promise(ok=>s.once('close',ok)))
      service.close()
      await Promise.all(closed)
    }
    rmSync(root,{force:true,recursive:true,maxRetries:3})
  })
  service=await startHome(activeFolder(root,true),'127.0.0.1',null,0)
  return {root,...service}
}

test('choose physical home interfaces and a real Tailscale interface, never bind to all networks',async t=>{
  const rows=interfaces(Object.fromEntries([
    ['LAN','192.168.1.3'],['WLAN','10.2.1.90'],['VirtualBox','192.168.89.88'],
    ['vEthernet (WSL)','172.17.0.1'],['Ethernet test','203.0.113.2'],['Carrier network','100.64.2.2'],
    ['Tailscale','100.100.2.33'],['Tailscale 2','192.168.0.100'],['Loopback','127.0.0.1'],
    ['本地连接* 1','192.168.137.1'],['IPv6','2001:db8::1']
  ].map(([name,address])=>[name,[{address,internal:false}]])))
  assert.deepEqual(rows.home.map(n=>n.ip),['192.168.1.3','10.2.1.90'])
  assert.deepEqual(rows.tail.map(n=>n.ip),['100.100.2.33'])
  for(const ip of ['192.168.1.3','172.16.0.1','172.31.0.1','10.0.1.2'])assert.ok(localAddress(ip))
  for(const ip of ['172.15.3.1','0.0.0.0','172.32.0.2','10.0.0.300','127.0.0.1'])assert.ok(!localAddress(ip))
  assert.ok(tailAddress('100.64.0.1') && tailAddress('100.127.255.254'))
  assert.ok(!tailAddress('100.63.255.254') && !tailAddress('100.128.0.0'))
  const root=workspace(t)
  await assert.rejects(()=>startHome(root,'0.0.0.0',null,0))
  await assert.rejects(()=>startHome(root,'192.168.0.3','198.51.100.2',0))
})
test('certificates remain stable after a restart, generate unique offline roles and expire local page',async t=>{
  const root=workspace(t)
  const h=await certificate(root,'192.168.1.8'), away=await certificate(root,'100.87.4.3')
  const hAgain=await certificate(root,'192.168.1.8')
  assert.equal(h.pin,hAgain.pin)
  assert.notEqual(h.pin,away.pin)
  assert.equal(h.pin.length,43)
  const auth=family(root)
  const html=await cards(auth,h,away)
  assert.equal((html.match(/data:image\/png;/g)||[]).length,5)
  assert.ok(!html.includes(away.key) && !html.includes(h.key))
  for(const role of Object.keys(auth.tokens)) {
    const code=invitation(auth,role,h,away)
    assert.equal(code.split('|').length,7)
    assert.equal(code.split('|')[0],'DM2')
    assert.equal(code.split('|')[6],away.pin)
    assert.ok(html.includes(code))
  }
  const timeout=process.platform==='win32'?7500:700
  const portal=await serveCards(html,timeout)
  t.after(()=>portal.close())
  assert.equal((await fetch(new URL('/',portal.url))).status,404)
  const page=await fetch(portal.url)
  assert.equal(page.status,200)
  assert.ok(page.headers.get('cache-control').includes('no-store'))
  assert.equal(await page.text(),html)
  await new Promise(ok=>setTimeout(ok,timeout+90))
  await assert.rejects(fetch(portal.url))
})
test('two roles using TLS, subscription, encrypted backup and non-destructive restore',async t=>{
  const {root,servers:[server],home,auth}=await start(t)
  safeWrite(join(root,'created.txt'),'1')
  function send(role,changes=[]){
    return new Promise((resolve,reject)=>{
      const body=JSON.stringify({family:auth.id,cursor:0,changes})
      const req=request({host:'127.0.0.1',port:server.address().port,path:'/v1/sync',method:'POST',ca:home.cert,agent:false,
        headers:{'Content-Type':'application/json','Authorization':'Bearer '+auth.tokens[role]}},res=>{
          assert.equal(res.statusCode,200)
          assert.ok(res.socket.authorized)
          const chunks=[]
          res.on('data',data=>chunks.push(data))
          res.on('end',()=>resolve(JSON.parse(Buffer.concat(chunks).toString())))
        })
      req.on('error',reject)
      req.end(body)
    })
  }
  const e={id:'2025-02-13.first',kind:'first',day:'2025-02-13',minute:540,rev:0,
        state:'done',amount:123,detail:'',note:'synthetic only',deleted:false,op:randomUUID()}
  assert.equal((await send('caretwo',[e])).acks[0].ok,true)
  assert.equal((await send('viewer')).items[0].amount,123)
  const past=activeFolder(root)
  const pw=randomUUID()
  const path=backup(root,pw)
  const locked=readFileSync(path,'utf8')
  assert.equal(JSON.parse(locked).version,2)
  assert.ok(!locked.includes(auth.tokens.caretwo))
  assert.throws(()=>recover(root,path,randomUUID()))
  assert.equal(activeFolder(root),past)
  const current=recover(root,path,pw)
  assert.notEqual(current,past)
  assert.equal(current,activeFolder(root))
  assert.ok(existsSync(join(past,'dami.sqlite')))
  const newAuth=family(current)
  assert.equal(newAuth.id,auth.id)
  assert.notEqual(newAuth.tokens.viewer,auth.tokens.viewer)
  const db=openStore(join(current,'dami.sqlite'))
  assert.equal(db.sync({cursor:0,changes:[]},'viewer').items[0].amount,123)
  db.close()
  const s=family(current,'careone')
  assert.notEqual(newAuth.tokens.careone,s.tokens.careone)
  assert.equal(newAuth.tokens.ownertwo,s.tokens.ownertwo)
  rmSync(join(current,'dami.sqlite'))
  assert.throws(()=>activeFolder(root,true))
})
