import {createHash,randomUUID,X509Certificate,createPrivateKey} from 'node:crypto'
import {readFileSync,writeFileSync,existsSync,renameSync,mkdirSync} from 'node:fs'
import {join} from 'node:path'
import {isIPv4} from 'node:net'
import {networkInterfaces} from 'node:os'
import {createServer} from 'node:http'
import {createRequire} from 'node:module'
import {createApp,family,names} from '../server/app.mjs'

const require=createRequire(import.meta.url)
const {certificates,qr}=existsSync(new URL('./libs.cjs',import.meta.url))
    ? require('./libs.cjs'):{certificates:require('selfsigned'),qr:require('qrcode')}
export const port=8433

export function localAddress(ip){
  return isIPv4(ip) && /^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/.test(ip)
}
export function tailAddress(ip){
  const [a,b]=ip.split('.').map(Number)
  return isIPv4(ip) && a===100 && b>=64 && b<=127
}
export function interfaces(all=networkInterfaces()){
  const home=[],tail=[]
  for(const [name,addresses] of Object.entries(all))for(const {address,internal} of addresses||[]){
    if(internal || !isIPv4(address)) continue
    if(/tailscale/i.test(name)){
      if(tailAddress(address))tail.push({ip:address,name})
    }else if(localAddress(address) && !/(hyper-v|vethernet|vmware|virtualbox|zerotier|wireguard|\bvpn\b|wsl|docker|loopback|bluetooth|wi-?fi direct|tap-windows|本地连接\*|local area connection\*)/i.test(name)) {
      home.push({ip:address,name:name.replace(/[\x00-\x1f]/g,'')})
    }
  }
  return {home,tail}
}
export function safeWrite(path,body){
  const tmp=path+'.'+randomUUID()+'.tmp'
  writeFileSync(tmp,body,{mode:0o600,flag:'wx'})
  renameSync(tmp,path)
}
function loadTLS(data,ip){
  const crt=new X509Certificate(data.cert)
  if(!crt.checkIP(ip) || !crt.checkPrivateKey(createPrivateKey(data.key))) throw Error('证书与电脑地址不一致。')
  return {ip,key:data.key,cert:data.cert,expires:Date.parse(crt.validTo),
    pin:createHash('sha256').update(crt.raw).digest('base64url')}
}

export function existingCertificate(dir,ip){
  if(!localAddress(ip) && !tailAddress(ip) && ip!=='127.0.0.1')throw Error('地址格式不正确。')
  return loadTLS(JSON.parse(readFileSync(join(dir,'link-'+ip+'.json'),'utf8')),ip)
}
export async function certificate(dir,ip){
  if(!localAddress(ip) && !tailAddress(ip) && ip!=='127.0.0.1')throw Error('只支持家庭地址。')
  mkdirSync(dir,{recursive:true,mode:0o700})
  const path=join(dir,'link-'+ip+'.json')
  if(existsSync(path)){
    const prev=existingCertificate(dir,ip)
    if(prev.expires>Date.now()+7*86400000) return prev
  }
  const pems=await certificates.generate([{name:'commonName',value:'Dami Home'}],{
    algorithm:'sha256',keySize:2048,
    notBeforeDate:new Date(Date.now()-24*3600000),notAfterDate:new Date(Date.now()+365*86400000),
    extensions:[
      {name:'basicConstraints',cA:false,critical:true},
      {name:'keyUsage',digitalSignature:true,keyEncipherment:true,critical:true},
      {name:'extKeyUsage',serverAuth:true},
      {name:'subjectAltName',altNames:[{type:7,ip}]}
    ]})
  const data={cert:pems.cert,key:pems.private}
  const tls=loadTLS(data,ip)
  safeWrite(path,JSON.stringify(data))
  return tls
}
export function invitation(auth,role,home,away){
  if(!Object.hasOwn(names,role) || !auth.tokens[role])throw Error('请选择自己的身份。')
  const url='https://'+home.ip+':'+port
  if(!away)return ['DM1',url,role,auth.tokens[role],home.pin].join('|')
  if(!localAddress(home.ip)||!tailAddress(away.ip))throw Error('请检查家里地址和外出地址。')
  return ['DM2',url,role,auth.tokens[role],home.pin,'https://'+away.ip+':'+port,away.pin].join('|')
}

export async function cards(auth,home,away,managed=false){
  const parts=[]
  for(const [role,name] of Object.entries(names)){
    const code=invitation(auth,role,home,away)
    const picture=await qr.toDataURL(code,{errorCorrectionLevel:'M',margin:4,scale:8})
    const help=role==='viewer'?'仅查看':role==='careone'||role==='caretwo'?'日常照护和提醒':'查看、预约和作息'
    parts.push('<details name="member"><summary>'+name+'<span>'+help+'</span></summary>'+
      '<img alt="请只给'+name+'本人拍摄" src="'+picture+'"><p>拍好后请收起这张码</p>'+
      '<details><summary>也可以复制完整文字</summary><code>'+code+'</code></details></details>')
  }
  return `<!doctype html><html lang="zh-CN"><meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <meta name="referrer" content="no-referrer"><title>小芽日记 · 家庭码</title>
    <style>
    *{box-sizing:border-box}body{margin:0;color:#1f3a33;background:#fbf9f3;font:18px/1.55 "Microsoft YaHei",sans-serif}
    main{margin:35px auto 70px;max-width:720px;padding:0 22px}
    small{font-size:16px;color:#17604b;font-weight:bold}h1{font-size:34px;margin:8px 0}
    header{padding:23px 26px;background:#ffedc2;border-radius:25px;margin-bottom:19px}
    p{margin:8px 0}summary{font-weight:bold;cursor:pointer;font-size:22px;padding:14px 20px}span{float:right;font-size:16px;color:#4a655d;margin-top:6px}
    details{margin:11px 0;background:white;border-radius:19px;border:1px solid #e1e7e2}
    details[open]{padding-bottom:12px}details[open]>summary{color:#17604b;background:#e3f4e9;border-radius:18px}
    details p{text-align:center;color:#9d422c}details details{margin:9px 18px}details details summary{font-size:16px}
    img{width:min(100%,420px);display:block;margin:auto;image-rendering:pixelated}code{display:block;word-break:break-all;padding:12px 15px;user-select:all}
    footer{font-size:16px;color:#52645c;margin:20px 4px}</style><main>
    <header><small>小芽日记　·　${away?'家庭 Wi-Fi ＋ 外出连接':'家庭 Wi-Fi'}</small>
    <h1>每人拍自己的家庭码</h1><p>手机打开「家人」→「用家庭码连接」或「重新连接家庭」→「拍一下家庭二维码」。</p>
    <p>先连家里的 Wi-Fi。请勿把整页发到群里。</p></header>
    ${parts.join('')}
    <footer>仅限本机查看，码页链接 10 分钟后失效。用完请关页面。${managed?'开机版在后台运行，关掉管理窗口不影响同步。再看请双击 07。':'保留同步窗口。再看时回到同步窗口输入 R 并回车。'}<br>
    ${away?'外出前打开手机流量和 Tailscale，关闭 Wi-Fi 后试一次「立即同步」。':'离家后手机照常打卡。回到家打开应用确认已同步。'}
    </footer></main></html>`
}

// Short-lived private page. No invitations on disk, stdout, command line, or the LAN server.
export async function serveCards(html,timeout=600000){
  const path='/'+randomUUID()
  const browser=createServer((req,res)=>{
    const ok=req.method==='GET' && req.url===path && req.headers.host===address && Date.now()<expires
    res.writeHead(ok?200:404,{
      'Content-Type':'text/html; charset=utf-8','Cache-Control':'no-store, private',
      'Referrer-Policy':'no-referrer','X-Content-Type-Options':'nosniff','X-Frame-Options':'DENY',
      'Content-Security-Policy':"default-src 'none'; img-src data:; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'"
    })
    res.end(ok?html:'')
  })
  const expires=Date.now()+timeout
  let address
  await listen(browser,'127.0.0.1',0)
  address='127.0.0.1:'+browser.address().port
  const close=()=>{clearTimeout(timer);browser.close();browser.closeAllConnections()}
  const timer=setTimeout(close,timeout)
  timer.unref()
  return {url:'http://'+address+path,close}
}
export function listen(server,ip,portNumber){
  return new Promise((resolve,reject)=>{
    server.once('error',reject)
    server.listen({host:ip,port:portNumber,exclusive:true},()=>{
      server.removeListener('error',reject)
      resolve(server)
    })
  })
}

export async function startHome(dir,homeIP,tailIP,portNumber=port){
  if(!localAddress(homeIP) && homeIP!=='127.0.0.1')throw Error('请选择家里的网络。')
  if(tailIP && !tailAddress(tailIP))throw Error('请先连接 Tailscale。')
  const home=await certificate(dir,homeIP)
  const away=tailIP?await certificate(dir,tailIP):null
  const servers=[]
  function close(){
    for(const s of servers){s.close();s.closeAllConnections()}
  }
  try {
    for(const site of [home,away].filter(Boolean)){
      const s=createApp(dir,{cert:site.cert,key:site.key})
      servers.push(s)
      await listen(s,site.ip,portNumber)
    }
    return {servers,home,away,close,auth:family(dir)}
  }catch(e){close();throw e}
}
