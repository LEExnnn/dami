// Invoked by the verified installer with the signed runtime already on this PC.
// Open the household read-only. The only writes go to the restricted backup
// directory. Snapshot includes WAL contents. Restore validation is isolated.
import { DatabaseSync } from 'node:sqlite'
import { join, isAbsolute } from 'node:path'
import { pathToFileURL } from 'node:url'
import { readFileSync, mkdtempSync, mkdirSync, rmSync } from 'node:fs'
import { strict as assert } from 'node:assert'

async function main(){
 const [code,source,vault] = process.argv.slice(2)
 assert(!process.stdin.isTTY && !process.stdout.isTTY && [code,source,vault].every(k=>isAbsolute(k)))
 const {restore}=await import(pathToFileURL(join(code,'server','app.mjs')))
 const {lockArchive,openArchive}=await import(pathToFileURL(join(code,'server','backup.mjs')))
 const sourceKey=join(source,'family.json')
 const auth=JSON.parse(readFileSync(sourceKey,'utf8'))
 const input=JSON.parse(readFileSync(0,'utf8'))
 assert(input.id===auth.id && /^[a-zA-Z0-9_-]{43}$/.test(input.phrase))
 const tmp=mkdtempSync(join(vault,'verify-'))
 try{
  const db=new DatabaseSync(join(source,'dami.sqlite'),{readOnly:true})
  const img=join(tmp,'image.db')
  try {
   db.exec('PRAGMA busy_timeout=4000')
   db.prepare('VACUUM INTO ?').run(img)
  } finally {db.close()}
  assert.deepEqual(auth,JSON.parse(readFileSync(sourceKey,'utf8')))
  const raw=JSON.stringify({version:1,auth,database:readFileSync(img,'base64')})
  const encrypted=lockArchive(raw,input.phrase)
  const decoded=openArchive(encrypted,input.phrase)
  assert(decoded===raw)
  const copy=join(tmp,'restored')
  mkdirSync(copy)
  restore(copy,decoded,{migration:true})
  assert.deepEqual(JSON.parse(readFileSync(join(copy,'family.json'),'utf8')),auth)
  process.stdout.write(encrypted)
 } finally {rmSync(tmp,{recursive:true,force:true,maxRetries:4})}
}
main().catch(()=>{process.exitCode=1})
