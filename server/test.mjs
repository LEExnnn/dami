import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { createApp, family, openStore, codes, archive, restore } from './app.mjs'
import { randomUUID } from 'node:crypto'
import { mkdtempSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
const tmp=mkdtempSync(join(tmpdir(),'dami-check-'))
const auth=family(tmp)
const api=createApp(tmp)
await new Promise(ok=>api.listen(0,'127.0.0.1',ok))
after(async()=>{await new Promise(ok=>api.close(ok));rmSync(tmp,{recursive:true})})
const request=async(role, changes=[], cursor=0, id=auth.id) => {
  const response=await fetch('http://127.0.0.1:'+api.address().port+'/v1/sync',{
    method:'POST',headers:{'Content-Type':'application/json',Authorization:'Bearer '+auth.tokens[role]},
    body:JSON.stringify({cursor,changes,family:id})})
  return {status:response.status,...await response.json()}
}
const entry=(kind='first')=>({
  id: '2025-02-12.'+kind,day:'2025-02-12',kind,minute:540,amount:0,state:'done',
  detail:'',note:'',deleted:false,rev:0,op:randomUUID(),by:'ownertwo'
})
test('未认证、串家庭和只读角色无法写入',async()=>{
  assert.equal((await request('x')).status,401)
  assert.equal((await request('caretwo',[entry()],0,randomUUID())).status,409)
  assert.equal((await request('ownertwo',[entry()])).status,403)
  assert.equal((await request('viewer',[entry()])).status,403)
  assert.equal((await request('careone',[],0,'')).family,auth.id)
  assert.equal((await request('careone',[entry()],0,'')).status,409)
})
test('两人同时记早奶，只有一条进入记录，重试幂等，家人能看到',async()=>{
  const a={...entry(),amount:151}, b={...entry(),amount:148}
  const pair=await Promise.all([request('careone',[a]),request('caretwo',[b])])
  assert.equal(pair.filter(r=>r.acks[0].ok).length,1)
  const [role,data] = pair[0].acks[0].ok ? ['careone',a] : ['caretwo',b]
  assert.equal((await request(role,[data])).cursor,1)
  const view=await request('viewer')
  assert.equal(view.items.length,1)
  assert.equal(view.items[0].by,role)
  assert.equal(view.items[0].amount,data.amount)
  assert.deepEqual((await request('ownerone',[],view.cursor)).items,[])
})
test('撤销和重新记录保留版本，旧设备不能悄悄写回去',async()=>{
  const del={...entry(),deleted:true,rev:1}
  assert.equal((await request('careone',[del])).cursor,2)
  assert.equal((await request('caretwo',[entry()])).acks[0].ok,false)
  assert.equal((await request('ownertwo',[],1)).items[0].deleted,true)
  assert.equal((await request('caretwo',[{...entry(),rev:2}])).cursor,3)
  const replay=(await request('careone',[del])).acks[0]
  assert.equal(replay.accepted,2)
  assert.equal(replay.entry.rev,3)
})
test('非法日期、超长备注、未核对营养品和非法时间都被拒绝，整批原子写入',async()=>{
  for (const bad of [{...entry(),day:'2026-02-31'},{...entry(),note:'a'.repeat(401)},entry('ad'),{...entry(),minute:1440}]){
    assert.equal((await request('careone',[entry('walk'),bad])).status,400)
  }
  assert.equal((await request('ownerone')).cursor,3)
  assert.equal((await request('careone',[{...entry('ad'),detail:'已确认不用'}])).status,200)
})
test('家长可以管理预约和时间表，无法通过改类型更改日常记录',async()=>{
  const e={...entry('visit'),id:randomUUID(),state:'planned',note:'儿保'}
  assert.equal((await request('ownerone',[e])).status,200)
  assert.equal((await request('viewer',[e])).status,403)
  assert.equal((await request('ownertwo',[{...entry('plan'),id:'family-plan',day:'2000-01-01',detail:'510,240,45,20,1230,15'}])).status,200)
  const n={...entry('note'),id:randomUUID()}
  const rev=(await request('careone',[n])).cursor
  assert.equal((await request('ownerone',[{...e,op:randomUUID(),id:n.id,rev}])).status,409)
})
test('跨页拉取、重新启动后继续、撤码',()=>{
  const store=openStore(join(tmp,'second.sqlite'))
  for(let i=0;i<5;i++)store.sync({changes:Array.from({length:50},()=>({...entry('note'),id:randomUUID()})),cursor:0},'caretwo')
  const first=store.sync({changes:[],cursor:0},'viewer')
  assert.equal(first.items.length,200)
  assert.equal(first.more,true)
  store.close()
  const next=openStore(join(tmp,'second.sqlite'))
  assert.equal(next.sync({changes:[],cursor:first.cursor},'viewer').items.length,50)
  next.close()
  assert.match(codes(auth,'https://home.example.org'),/DM1\|https:\/\/home.example.org\|careone\|/)
  const updated=family(tmp,'caretwo')
  assert.notEqual(updated.tokens.caretwo,auth.tokens.caretwo)
  assert.equal(updated.tokens.ownerone,auth.tokens.ownerone)
})
test('在线备份保持原家庭和版本，拒绝覆盖现有记录',()=>{
  const saved=archive(tmp)
  const target=join(tmp,'restored')
  assert.throws(()=>restore(tmp,saved))
  assert.throws(()=>restore(target,JSON.stringify({...JSON.parse(saved),database:'dGVzdA=='})))
  restore(target,saved)
  assert.equal(family(target).id,auth.id)
  const recovered=openStore(join(target,'dami.sqlite'))
  const state=recovered.sync({changes:[],cursor:0},'viewer')
  assert.equal(state.cursor,7)
  assert.equal(state.items.find(e=>e.kind==='first').rev,3)
  recovered.close()
})
test('换手只记真实身份，别人不能替我修改，不向夜里排碰头提醒',async()=>{
  const hand={...entry('handoff'),id:randomUUID(),minute:775,detail:'1 小时'}
  const saved=await request('caretwo',[hand])
  assert.equal(saved.status,200)
  const item=saved.acks[0].entry
  assert.equal(item.by,'caretwo')
  const adjusted={...item,op:randomUUID(),detail:'30 分钟'}
  assert.equal((await request('careone',[adjusted])).status,403)
  assert.equal((await request('caretwo',[adjusted])).status,200)
  assert.equal((await request('caretwo',[{...hand,id:randomUUID(),op:randomUUID(),minute:1300}])).status,400)
  assert.equal((await request('caretwo',[{...hand,id:randomUUID(),op:randomUUID(),detail:'任意时间'}])).status,400)
  assert.equal((await request('careone',[{...hand,id:randomUUID(),op:randomUUID(),minute:1370,detail:'只记接手'}])).status,200)
})

test('旧手机只改时间，保留家里已暂停的食材，兼容明确清空和重试',()=>{
  const db=openStore(':memory:')
  try {
    const plan={...entry('plan'),id:'family-plan',day:'2000-01-01',detail:'510,240,45,20,1230,15',note:'foods1|ri,be|',minute:0}
    const send=(change,role='ownertwo')=>db.sync({cursor:0,changes:[change]},role).acks[0]
    const fresh=send(plan).entry
    const hold=send({...fresh,op:randomUUID(),note:'foods1|ri|be'},'careone').entry
    const oldTime={...hold,op:randomUUID(),note:'',detail:'540,240,45,20,1230,15'}
    const saved=send(oldTime,'ownerone')
    assert.ok(saved.ok)
    assert.equal(saved.entry.note,hold.note)
    assert.equal(saved.entry.detail,oldTime.detail)
    assert.deepEqual(send(oldTime,'ownerone'),saved)
    const reader=db.sync({cursor:fresh.rev,changes:[]},'viewer').items
    assert.equal(reader.length,1)
    assert.equal(reader[0].note,hold.note)
    assert.equal(reader[0].by,'ownerone')
    const wrong=send({...fresh,op:randomUUID(),note:''})
    assert.equal(wrong.ok,false)
    assert.equal(wrong.entry.note,hold.note)
    const cleared=send({...saved.entry,op:randomUUID(),note:'foods1||'})
    assert.equal(cleared.entry.note,'foods1||')
  } finally { db.close() }
})
