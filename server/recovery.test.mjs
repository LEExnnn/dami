import {test} from 'node:test'
import assert from 'node:assert/strict'
import {archive,restore,openStore,createApp,family} from './app.mjs'
import {lockArchive,openArchive} from './backup.mjs'
import {randomUUID} from 'node:crypto'
import {mkdtempSync,rmSync,readFileSync,writeFileSync} from 'node:fs'
import {join} from 'node:path'
import {tmpdir} from 'node:os'
import {DatabaseSync} from 'node:sqlite'
import {spawnSync} from 'node:child_process'
import {fileURLToPath} from 'node:url'

function fixture(t) {
  const base=mkdtempSync(join(tmpdir(),'dami-v11-'))
  t.after(()=>rmSync(base,{force:true,recursive:true}))
  const folder=join(base,'initial')
  const auth=family(folder)
  const store=openStore(join(folder,'dami.sqlite'))
  t.after(()=>store.close())
  const add=(n=1)=>({day:'2025-02-13',kind:'note',minute:500+n,amount:0,state:'done',detail:'',
    note:'simulation-'+n,id:randomUUID(),deleted:false,rev:0,op:randomUUID(),by:'careone'})
  const push=(changes,cursor=0)=>store.sync({changes,cursor},'caretwo')
  return {base,folder,auth,store,add,push}
}

test('withdrawal scrubs returned content, replay, existing 1.0 rows and the next backup',t=>{
  const {folder,base,add,push}=fixture(t)
  const e=add()
  const accepted=push([e]).acks[0].entry
  const undo={...accepted,op:randomUUID(),deleted:true}
  const result=push([undo]).acks[0].entry
  assert.ok(result.deleted)
  assert.equal(result.note,'')
  assert.equal(result.minute,0)
  assert.equal(push([e]).acks[0].entry.note,'')
  const file=join(folder,'dami.sqlite')
  const old=new DatabaseSync(file)
  old.prepare('UPDATE items SET data=? WHERE id=?').run(JSON.stringify({...result,note:e.note,detail:'old',amount:42,minute:501}),e.id)
  old.close()
  const copy=join(base,'copy')
  restore(copy,archive(folder))
  const s=openStore(join(copy,'dami.sqlite'))
  assert.deepEqual(s.sync({cursor:0,changes:[]},'viewer').items,[result])
  s.close()
})
test('recovery changes the generation before any phone may submit an old revision',async t=>{
  const {folder,base,auth,add,push}=fixture(t)
  push([add()])
  const older=archive(folder)
  push([add(2)])
  const where=join(base,'restored')
  restore(where,older)
  const fresh=family(where)
  assert.equal(fresh.id,auth.id)
  assert.ok(fresh.epoch)
  for(const r in auth.tokens)assert.notEqual(fresh.tokens[r],auth.tokens[r])
  const api=createApp(where)
  await new Promise(ok=>api.listen(0,'127.0.0.1',ok))
  t.after(()=>new Promise(ok=>api.close(ok)))
  const req=async(changes,cursor,epoch,id=auth.id,token=fresh.tokens.careone)=>{
    const response=await fetch('http://127.0.0.1:'+api.address().port+'/v1/sync',{
      method:'POST',headers:{'Content-Type':'application/json',Authorization:'Bearer '+token},
      body:JSON.stringify({changes,cursor,epoch,family:id})})
    return {status:response.status,...await response.json()}
  }
  assert.equal((await req([],0,'','',auth.tokens.careone)).status,401)
  assert.equal((await req([],0,'','')).epoch,fresh.epoch)
  assert.equal((await req([add(3)],1,fresh.epoch)).cursor,2)
  assert.equal((await req([add(4)],2,'')).status,409)
  assert.equal((await req([],2,undefined)).status,409)
  const full=await req([],0,fresh.epoch)
  assert.equal(full.cursor,2)
  assert.deepEqual(full.items.map(x=>x.note),['simulation-1','simulation-3'])
  const latest=join(base,'latest')
  restore(latest,archive(where),{migration:true})
  assert.deepEqual(family(latest),fresh)
  assert.throws(()=>restore(latest,older))
})
test('encrypted export contains no readable identity and checks passphrase and file integrity',t=>{
  const {auth,folder}=fixture(t)
  const raw=archive(folder)
  const pw=randomUUID()
  assert.throws(()=>lockArchive(raw,'short'))
  const sealed=lockArchive(raw,pw)
  assert.ok(!sealed.includes(auth.id) && !sealed.includes(auth.tokens.careone) && !sealed.includes(pw))
  assert.equal(openArchive(sealed,pw),raw)
  assert.throws(()=>openArchive(sealed,randomUUID()))
  const altered=JSON.parse(sealed)
  altered.tag=Buffer.alloc(16).toString('base64')
  assert.throws(()=>openArchive(JSON.stringify(altered),pw))
})
test('actual command line supports encrypted files and explicit latest move without overwriting',t=>{
  const {auth,base,folder,add,push}=fixture(t)
  push([add()])
  const pw=randomUUID()
  const app=fileURLToPath(new URL('./app.mjs',import.meta.url))
  function run(dir,args,input=pw){
    return spawnSync(process.execPath,['--no-warnings',app,...args],{encoding:'utf8',
        env:{...process.env,DAMI_DATA:dir,DAMI_PASSPHRASE_FILE:''},input,maxBuffer:5000000})
  }
  const res=run(folder,['export'])
  assert.equal(res.status,0)
  assert.equal(JSON.parse(res.stdout).version,2)
  assert.ok(!res.stderr.includes(pw))
  const path=join(base,'file.dami')
  writeFileSync(path,res.stdout)
  const out=join(base,'out')
  assert.notEqual(run(out,['restore',path],randomUUID()).status,0)
  assert.equal(run(out,['restore',path]).status,0)
  assert.notEqual(family(out).epoch,auth.epoch)
  const stdin=join(base,'streamed')
  assert.equal(run(stdin,['restore','--pipe'],pw+'\n'+res.stdout).status,0)
  assert.equal(family(stdin).id,auth.id)
  const latest=join(base,'latest')
  assert.equal(run(latest,['restore',path,'--move-latest']).status,0)
  assert.deepEqual(family(latest),auth)
  assert.notEqual(run(latest,['restore',path]).status,0)
  const legacy=join(base,'old')
  writeFileSync(path,archive(folder))
  assert.equal(run(legacy,['restore',path]).status,0)
  assert.equal(family(legacy).id,auth.id)
  assert.ok(family(legacy).epoch)
})
test('missing family file cannot silently attach a different family to existing data',t=>{
  const {folder}=fixture(t)
  rmSync(join(folder,'family.json'))
  assert.throws(()=>family(folder))
})

test('a new code initializes the database, an existing identity never recreates missing data',t=>{
  const {base}=fixture(t)
  const dest=join(base,'new')
  const a=family(dest)
  assert.equal(a.id,family(dest).id)
  const db=join(dest,'dami.sqlite')
  rmSync(db)
  assert.throws(()=>createApp(dest))
  assert.throws(()=>family(dest,'ownertwo'))
  writeFileSync(db,'')
  assert.throws(()=>createApp(dest))
  assert.throws(()=>archive(dest))
})
