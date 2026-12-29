// Run the local page's real JavaScript against throwaway DOM and fetch substitutes.
import {readFileSync} from 'node:fs'
import {runInNewContext} from 'node:vm'
import {test} from 'node:test'
import assert from 'node:assert/strict'

test('key entry stays local, requires a deliberate test and never returns to markup',async()=>{
  const html=readFileSync(new URL('./console.html',import.meta.url),'utf8')
  const script=html.split('<script nonce="__NONCE__">')[1].split('</script>')[0]
  const ids=[...html.matchAll(/ id="([^"]+)"/g)].map(v=>v[1])
  assert.equal(ids.length,new Set(ids).size)
  assert.match(html,/type="password" id="coachKey"[^>]*autocomplete="new-password"/)
  const e=Object.fromEntries(ids.map(id=>[id,{textContent:'',value:'',hidden:false,removeAttribute(){},append(){},replaceChildren(){}}]))
  const posts=[]
  let accept=false
  const browser={document:{getElementById:id=>e[id],querySelectorAll:()=>[],addEventListener(){},createElement:()=>({})},
    window:{addEventListener(){}},confirm:()=>accept,alert:()=>{},setTimeout:()=>0,clearTimeout(){},
    fetch:async (url,opt={})=>{
      if(opt.method==='POST')posts.push({url,...opt})
      else {assert.equal(url,'state');assert.equal(opt.body,undefined)}
      return {ok:true,json:async()=>({Screen:'live',Coach:'upgrade'})}
    }}
  runInNewContext(script,browser)
  await new Promise(resolve=>setImmediate(resolve))
  assert.equal(e.upgrade.hidden,false)
  assert.equal(e.credentials.hidden,true)
  e.upgradeNow.onclick()
  assert.equal(posts.length,0)
  accept=true
  e.upgradeNow.onclick()
  assert.equal(posts[0].url,'coach-update')
  const update=state=>browser.draw({Screen:'live',Coach:state})
  update('off')
  const demo='sk-'+'B'.repeat(28)
  e.coachKey.value=demo
  update('off')
  assert.equal(e.coachKey.value,demo)
  accept=false
  e.coachEnable.onclick()
  assert.equal(posts.length,1)
  accept=true
  e.coachEnable.onclick()
  e.coachEnable.onclick()
  assert.equal(posts.length,2)
  assert.equal(posts[1].url,'coach-enable')
  assert.deepEqual(JSON.parse(posts[1].body),{key:demo})
  assert.equal(posts[1].headers['X-Dami'],'__NONCE__')
  assert.equal(posts[1].redirect,'error')
  assert.equal(e.coachKey.value,'')
  update('on')
  assert.ok(!JSON.stringify(e).includes(demo))
  assert.equal(e.coachClear.hidden,false)
  e.coachClear.onclick()
  assert.equal(posts[2].url,'coach-clear')
  assert.equal(posts[2].body,undefined)
  update('off')
  e.coachKey.value=demo
  browser.end('done')
  assert.equal(e.coachKey.value,'')
  assert.equal(e.assistant.hidden,true)
})
