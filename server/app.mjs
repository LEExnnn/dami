import { DatabaseSync } from 'node:sqlite'
import { createHash, randomBytes, randomUUID, timingSafeEqual, X509Certificate } from 'node:crypto'
import { existsSync, mkdirSync, writeFileSync, readFileSync, renameSync, rmSync, statSync } from 'node:fs'
import { join, resolve } from 'node:path'
import { createServer as plain } from 'node:http'
import { createServer as secure } from 'node:https'
import { pathToFileURL } from 'node:url'

export const names = {careone:'照护甲', caretwo:'照护乙', viewer:'观察员', ownerone:'管理甲', ownertwo:'管理乙'}
const secret = () => randomBytes(32).toString('base64url')
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/
const scheduled = new Set('wake ready ad first wash nap walk cook back meal noon clean lunchNap afterWalk d3 after stroll dusk play bedPrep last bed store'.split(' '))
const flexible = new Set('night milk diaper poo asleep awake bath swim handoff note visit'.split(' '))
const milks = new Set('night milk first noon after last'.split(' '))
const int = (n,max, min=0) => Number.isSafeInteger(n) && n>=min && n<=max
const str = (s,n) => typeof s === 'string' && s.length <= n && !/[\x00-\x08\x0B-\x1F\x7F]/.test(s)
const digest = s => createHash('sha256').update(s).digest()
function requireThat(ok, status = 400) {
  if (!ok) throw Object.assign(new Error('request rejected'),{status})
}

export function family(dir, rotate) {
  mkdirSync(dir,{mode:0o700,recursive:true})
  const file=join(dir,'family.json')
  const exists=existsSync(file)
  const database=join(dir,'dami.sqlite')
  if(!exists && existsSync(database)) throw Error("家庭身份文件缺失，请从备份恢复到空目录")
  if(exists && (!existsSync(database)||statSync(database).size===0))
    throw Error("家庭记录文件缺失或为空，请从备份恢复。不要用原家庭码新建空库。")
  const auth=exists ? JSON.parse(readFileSync(file,'utf8')) :
    {id:randomUUID(), tokens:Object.fromEntries(Object.keys(names).map(k => [k,secret()]))}
  if (rotate) {
    requireThat(Object.hasOwn(names,rotate))
    auth.tokens[rotate]=secret()
  }
  if (!exists || rotate) {
    // Creating codes for a new family also initializes its empty ledger. For an
    // existing identity a missing database must never silently reset the cursor.
    if(!exists) openStore(database).close()
    const tmp=file+'.'+randomUUID()
    writeFileSync(tmp, JSON.stringify(auth,null,2), {mode:0o600,flag:'wx'})
    renameSync(tmp,file)
  }
  return auth
}

function identify(auth, header) {
  requireThat(typeof header==='string' && /^Bearer [A-Za-z0-9_-]{43}$/.test(header),401)
  const candidate=digest(header.slice(7))
  let role
  for(const [name,value] of Object.entries(auth.tokens)) {
    if (timingSafeEqual(candidate,digest(value))) role=name
  }
  requireThat(role,401)
  return role
}

function slim(e) {
  if(!e.deleted) return e
  const {id,day,kind,by,rev}=e
  return {id,day,kind,by,rev,deleted:true,minute:0,state:'done',note:'',detail:'',amount:0}
}

function validate(e,role) {
  requireThat(e && typeof e==='object' && str(e.op,36) && uuid.test(e.op))
  requireThat(role==='careone'||role==='caretwo'||(role!=='viewer' && ['plan','visit'].includes(e.kind)),403)
  requireThat(str(e.id,48) && str(e.day,10) && /^20\d\d-\d\d-\d\d$/.test(e.day) &&
    !isNaN(Date.parse(e.day)) && new Date(e.day).toISOString().slice(0,10)===e.day)
  requireThat(int(e.minute,1439) && int(e.amount,999) && int(e.rev,Number.MAX_SAFE_INTEGER) &&
    typeof e.deleted==='boolean' && str(e.note,400) && str(e.detail,80))
  if (e.kind==='plan') {
    const ranges=[[450,570],[180,270],[20,90],[10,45],[1170,1290],[5,30]]
    const values=e.detail.split(',')
    requireThat(e.id==='family-plan' && e.day==='2000-01-01' && values.length===6 &&
      values.every((v,i)=> /^\d{1,4}$/.test(v) && int(+v,ranges[i][1],ranges[i][0])))
  } else if (scheduled.has(e.kind)) requireThat(e.id===e.day+'.'+e.kind)
  else requireThat(flexible.has(e.kind) && uuid.test(e.id))
  requireThat(e.state==='done' || (scheduled.has(e.kind) && e.state==='skip') ||
    (e.kind==='visit' && e.state==='planned'))
  if (e.deleted) return slim({...e,by:role})
  if (e.kind==='handoff') {
    const durations={'只记接手':0,'30 分钟':30,'1 小时':60,'1 个半小时':90,'2 小时':120}
    requireThat(Object.hasOwn(durations,e.detail))
    const gap=durations[e.detail]
    requireThat(!gap || int(e.minute+gap,1320,390))
  }
  if (e.kind==='visit') requireThat(e.note.trim() && e.note.length<=100)
  if (e.amount>0) requireThat(milks.has(e.kind) && e.state==='done' && e.detail!=='亲喂')
  if (['ad','d3'].includes(e.kind) && e.state==='done')
    requireThat(['已按医嘱使用','已确认不用'].includes(e.detail))
  const {id, day, kind, minute, state, amount, note, detail, deleted}=e
  return {id,day,kind,minute,state,amount,note,detail,deleted,by:role}
}

export function openStore(path) {
  const db=new DatabaseSync(path)
  db.exec(`PRAGMA journal_mode=WAL; PRAGMA synchronous=FULL; PRAGMA busy_timeout=3000;
    CREATE TABLE IF NOT EXISTS items(id TEXT PRIMARY KEY, rev INTEGER NOT NULL UNIQUE, data TEXT NOT NULL);
    CREATE TABLE IF NOT EXISTS ops(op TEXT PRIMARY KEY, id TEXT NOT NULL, rev INTEGER NOT NULL, role TEXT NOT NULL);
    CREATE TABLE IF NOT EXISTS meta(head INTEGER NOT NULL);
    INSERT INTO meta SELECT 0 WHERE NOT EXISTS (SELECT 1 FROM meta);`)
  // Version 1.0 kept details on withdrawn records. Keep IDs and revisions only.
  const scrub=db.prepare('UPDATE items SET data=? WHERE id=?')
  for(const r of db.prepare("SELECT id,data FROM items WHERE data LIKE ?").all('%"deleted":true%')) {
    const entry=JSON.parse(r.data)
    if(entry.deleted && (entry.note || entry.detail || entry.minute || entry.amount || entry.state!=='done'))
      scrub.run(JSON.stringify(slim(entry)),r.id)
  }
  const lookup=db.prepare('SELECT data FROM items WHERE id=?')
  const operation=db.prepare('SELECT id,rev,role FROM ops WHERE op=?')
  const remember=db.prepare('INSERT INTO ops VALUES(?,?,?,?)')
  const put=db.prepare('INSERT OR REPLACE INTO items VALUES(?,?,?)')
  const since=db.prepare('SELECT data FROM items WHERE rev>? ORDER BY rev LIMIT 201')
  const head=db.prepare('SELECT head FROM meta')
  const advance=db.prepare('UPDATE meta SET head=?')
  return {
    close(){db.close()},
    sync(body,role){
      requireThat(body && int(body.cursor,Number.MAX_SAFE_INTEGER) && Array.isArray(body.changes) && body.changes.length<=50)
      const valid=body.changes.map(e=>validate(e,role))
      requireThat(new Set(valid.map(e=>e.id)).size===valid.length)
      db.exec('BEGIN IMMEDIATE')
      try {
        let revision=head.get().head
        requireThat(body.cursor<=revision,409)
        const acks=body.changes.map((request,i)=>{
          const data=valid[i], op=request.op
          const row=lookup.get(data.id)
          const current=row ? JSON.parse(row.data):null
          const prior=operation.get(op)
          if (prior) {
            requireThat(prior.id===data.id && prior.role===role,409)
            return {op,ok:true,entry:current,accepted:prior.rev}
          }
          requireThat(!current || current.kind===data.kind,409)
          if (current?.kind==='handoff') requireThat(current.by===role,403)
          if ((current?.rev??0)!==request.rev) {
            requireThat(current,409)
            return {op,ok:false,entry:current}
          }
          // A 1.1 phone edits only the six times and always sends an empty note.
          // Do not let that erase a food pause, even on a phone which has not yet
          // downloaded the intervening revision. An explicit clear uses foods1||.
          if (data.kind==='plan' && !data.deleted && data.note==='' && !current?.deleted &&
              current?.note?.startsWith('foods1|')) data.note=current.note
          const entry={...data,rev:++revision}
          put.run(entry.id,revision,JSON.stringify(entry))
          remember.run(op,entry.id,revision,role)
          return {op,ok:true,entry,accepted:revision}
        })
        advance.run(revision)
        const batch=since.all(body.cursor)
        const items=batch.slice(0,200).map(r=>JSON.parse(r.data))
        db.exec('COMMIT')
        return {acks,items,cursor:items.at(-1)?.rev??body.cursor,more:batch.length>200}
      } catch(e) {db.exec('ROLLBACK');throw e}
    }
  }
}

export function createApp(dir, tls) {
  const auth=family(dir)
  const store=openStore(join(dir,'dami.sqlite'))
  const blocks=new Map()
  const handle=async (req,res) => {
    function send(status,obj) {
      res.writeHead(status,{'Content-Type':'application/json; charset=utf-8','Cache-Control':'no-store',
        'X-Content-Type-Options':'nosniff'})
      res.end(JSON.stringify(obj))
    }
    try {
      if(req.method==='GET' && req.url==='/health') return send(200,{ok:true})
      requireThat(req.method==='POST' && req.url==='/v1/sync',404)
      const addr=req.socket.remoteAddress
      const rate=blocks.get(addr)
      if(!rate || rate.until<Date.now()) {
        if(blocks.size>=2048) blocks.clear()
        blocks.set(addr,{until:Date.now()+60000,count:1})
      } else requireThat(++rate.count<=600,429)
      const role=identify(auth,req.headers.authorization)
      requireThat(req.headers['content-type']?.split(';')[0]==='application/json',415)
      const chunks=[]
      let size=0
      for await(const chunk of req) {
        size+=chunk.length
        requireThat(size<=160*1024,413)
        chunks.push(chunk)
      }
      let body
      try {body=JSON.parse(Buffer.concat(chunks).toString())} catch {requireThat(false)}
      requireThat(body && (body.family===auth.id || (body.family==='' && body.changes?.length===0)),409)
      // Recovery keeps the family id, but starts a new cursor generation. A stale phone
      // must not submit queued entries using revisions from the old generation.
      if(body.family && (body.epoch??'')!==(auth.epoch??'')) return send(409,{error:'RESTORED'})
      const result=store.sync(body,role)
      send(200,{family:auth.id,epoch:auth.epoch??'',role,...result})
    } catch(e) {
      const status=e.status||500
      if(status===500) console.error('Storage/request error',e.code || 'unknown')
      send(status,{error:status})
    }
  }
  const server=tls ? secure({...tls,minVersion:'TLSv1.2'},handle):plain(handle)
  server.requestTimeout=15000
  server.headersTimeout=10000
  server.on('close',()=>store.close())
  return server
}


export function archive(dir) {
  const file=join(dir,'dami.sqlite')
  const key=join(dir,'family.json')
  if(!existsSync(file)||!existsSync(key)||statSync(file).size===0) throw Error('没有找到完整的家庭数据，请确认目录')
  openStore(file).close()
  const db=new DatabaseSync(file)
  const temp=join(dir,randomUUID()+'.backup')
  try {
    db.prepare('VACUUM INTO ?').run(temp)
    return JSON.stringify({version:1,auth:JSON.parse(readFileSync(key,'utf8')),
      database:readFileSync(temp).toString('base64')})
  } finally {
    db.close()
    rmSync(temp,{force:true})
  }
}

// Restore only to a fresh, empty deployment. Never replace an existing family.
export function restore(dir,text,{migration=false}={}) {
  mkdirSync(dir,{mode:0o700,recursive:true})
  const {version,auth,database}=JSON.parse(text)
  const file=join(dir,'dami.sqlite'),key=join(dir,'family.json')
  if(existsSync(file)||existsSync(key)) throw Error('只允许恢复到空目录，请保留现有家庭')
  requireThat(version===1 && uuid.test(auth.id) && Object.keys(auth.tokens).length===5 &&
    Object.keys(names).every(k=>/^[A-Za-z0-9_-]{43}$/.test(auth.tokens[k])))
  if(auth.epoch) requireThat(uuid.test(auth.epoch))
  if(!migration) {
    auth.epoch=randomUUID()
    auth.tokens=Object.fromEntries(Object.keys(names).map(k=>[k,secret()]))
  }
  const temp=join(dir,randomUUID()+'.restore')
  writeFileSync(temp,Buffer.from(database,'base64'),{flag:'wx',mode:0o600})
  try {
    const db=new DatabaseSync(temp,{readOnly:true})
    try {
      requireThat(db.prepare('PRAGMA integrity_check').get().integrity_check==='ok')
      requireThat(db.prepare('SELECT count(*) AS n FROM meta').get().n===1)
      db.prepare('SELECT data FROM items ORDER BY rev LIMIT 1').get()
      db.prepare('SELECT id FROM ops LIMIT 1').get()
    } finally {db.close()}
    // Convert 1.0 archives before they can be shared by a fresh installation.
    openStore(temp).close()
    renameSync(temp,file)
    try { writeFileSync(key,JSON.stringify(auth),{flag:'wx',mode:0o600}) }
    catch(e){ rmSync(file,{force:true}); throw e }
  } finally {rmSync(temp,{force:true})}
}

export function codes(auth,url,pin='') {
  const u=new URL(url)
  requireThat(u.protocol==='https:' && !u.username && !u.password && u.pathname==='/' && !u.search && !u.hash)
  return Object.entries(auth.tokens).map(([role,t])=>names[role]+'\n'+['DM1',u.origin,role,t,pin].join('|')).join('\n\n')
}

if(process.argv[1] && pathToFileURL(resolve(process.argv[1])).href===import.meta.url) {
  process.umask(0o077)
  const dir=resolve(process.env.DAMI_DATA || 'data')
  const [cmd='serve',arg]=process.argv.slice(2)
  if(cmd==='export') {
    if(process.stdout.isTTY) throw Error('请重定向到私密的备份文件。')
    const {readSecret,lockArchive}=await import('./backup.mjs')
    process.stdout.write(lockArchive(archive(dir),await readSecret(true)))
  } else if(cmd==='restore') {
    const {readSecret,openArchive}=await import('./backup.mjs')
    const piped=arg==='--pipe'
    let text=readFileSync(!piped && arg && arg!=='-'?arg:0,'utf8')
    let phrase
    if(piped){
      const split=text.indexOf('\n')
      if(split<0)throw Error('请用 cloud-backup.sh 恢复。')
      phrase=text.slice(0,split).replace(/\r$/,'')
      text=text.slice(split+1)
    }
    const raw=JSON.parse(text).version===1 ? text : openArchive(text,phrase??await readSecret(false))
    const migration=process.argv[4]==='--move-latest'
    restore(dir,raw,{migration})
    console.log(migration?'已迁入最新数据，核对后再继续使用。':'已从备份恢复。请重新生成家庭码，逐台重连核对。')
  } else if (cmd==='rotate') {
    if(!arg) throw Error('选择身份 careone / caretwo / viewer / ownerone / ownertwo')
    family(dir,arg)
    console.log('已更新，请重启服务并重新取码。')
  } else if(cmd==='codes') {
    const cert=process.env.DAMI_CERT
    const pin=cert ? digest(new X509Certificate(readFileSync(cert)).raw).toString('base64url'):''
    console.log(codes(family(dir),arg,pin))
  } else if(cmd==='serve') {
    const tls=process.env.DAMI_CERT?{cert:readFileSync(process.env.DAMI_CERT),key:readFileSync(process.env.DAMI_KEY)}:null
    const port=Number(process.env.PORT||8433)
    const host=process.env.HOST||'127.0.0.1'
    if (!tls && host!=='127.0.0.1' && process.env.BEHIND_PROXY!=='yes') throw Error('需要 HTTPS')
    const server=createApp(dir,tls)
    server.listen(port,host,()=>console.log('小芽家庭服务已启动，端口 '+port))
    for (const name of ['SIGTERM','SIGINT']) process.on(name,()=>server.close())
  } else throw Error('Unknown command')
}
