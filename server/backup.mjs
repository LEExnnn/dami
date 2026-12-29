import {scryptSync,randomBytes,createCipheriv,createDecipheriv} from 'node:crypto'
import {readFileSync} from 'node:fs'
import {Writable} from 'node:stream'
import {createInterface} from 'node:readline/promises'

const label=Buffer.from('SproutSample family backup v2')
function derive(password,salt){
  if(typeof password!=='string'||password.trim().length<10)throw Error('备份口令至少 10 个字符，请单独保管。')
  return scryptSync(password.normalize('NFC'),salt,32,{N:131072,r:8,p:1,maxmem:192*1024*1024})
}
export function lockArchive(raw,password){
  const salt=randomBytes(16),iv=randomBytes(12)
  const key=derive(password,salt)
  try {
    const cipher=createCipheriv('aes-256-gcm',key,iv)
    cipher.setAAD(label)
    const sealed=Buffer.concat([cipher.update(raw,'utf8'),cipher.final()])
    return JSON.stringify({version:2,salt:salt.toString('base64'),iv:iv.toString('base64'),
      tag:cipher.getAuthTag().toString('base64'),encrypted:sealed.toString('base64')})
  } finally {key.fill(0)}
}
export function openArchive(text,password){
  const field=x=>Buffer.from(x,'base64')
  const j=JSON.parse(text)
  if(j.version!==2||field(j.salt).length!==16||field(j.iv).length!==12||field(j.tag).length!==16)
    throw Error('请选择电脑导出的家庭备份文件。')
  const key=derive(password,field(j.salt))
  try{
    const cipher=createDecipheriv('aes-256-gcm',key,field(j.iv))
    cipher.setAAD(label)
    cipher.setAuthTag(field(j.tag))
    return Buffer.concat([cipher.update(field(j.encrypted)),cipher.final()]).toString('utf8')
  }catch{throw Error('备份口令不对或文件不完整，没有写入任何数据。')}
  finally{key.fill(0)}
}

// Keep the passphrase out of the argument list, output files and screen.
export async function readSecret(confirm=false) {
  if(process.env.DAMI_PASSPHRASE_FILE) return readFileSync(process.env.DAMI_PASSPHRASE_FILE,'utf8').replace(/[\r\n]+$/,'')
  if(!process.stdin.isTTY){
    const line=readFileSync(0,'utf8').replace(/[\r\n]+$/,'')
    if(!line) throw Error('请输入备份口令，或设置仅自己可读的口令文件路径。')
    return line
  }
  const hidden = new Writable({write(chunk,enc,cb){cb()}})
  const rl=createInterface({input:process.stdin,output:hidden,terminal:true,historySize:0})
  const ask=async msg=>{process.stderr.write(msg);const out=await rl.question('');process.stderr.write('\n');return out}
  try{
    const pw=await ask(confirm?'请设至少 10 个字符的备份口令，输入时不显示。请牢记，丢了无法找回。\n口令  ':'请输入备份口令，输入时不显示  ')
    if(confirm && pw!==await ask('请再输入一次  '))throw Error('两次口令不一致。')
    return pw
  }finally{rl.close()}
}
