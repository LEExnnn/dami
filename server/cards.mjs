import { spawnSync } from 'node:child_process'
import { readFileSync,writeFileSync } from 'node:fs'

// Feed through stdin to avoid exposing secret codes in process arguments.
const source=readFileSync(0,'utf8').replace(/\r\n?/g,'\n').trim()
const cards=source.split(/\n\s*\n/).map(chunk=>{
    const [name,code]=chunk.trim().split('\n')
    if(!/^(管理甲|管理乙|照护乙|照护甲|观察员)$/.test(name) ||
       !/^DM1\|https:\/\/[a-zA-Z0-9.:\[\]-]+\|[a-z]+\|[A-Za-z0-9_-]{43}\|[A-Za-z0-9_-]*$/.test(code)) throw Error('不是完整的五份家庭码')
    const img=spawnSync('qrencode',['-t','PNG','-o','-','-s','9','-m','4','-l','M'],{input:code})
    const tag=img.status===0 ? '<img alt="家庭二维码" src="data:image/png;base64,'+img.stdout.toString('base64')+'">':'<p>没有找到 qrencode，可复制下方整行文字。</p>'
    return '<details name="member"><summary>'+name+'</summary>'+tag+
        '<p>在「家人」里点「用家庭码连接」，用系统相机拍上方方码，或复制下面整行。</p><code>'+code+'</code></details>'
})
if(cards.length!==5)throw Error('五份家庭码不完整')
const html=`<!DOCTYPE html><html lang="zh"><meta charset="utf-8"><title>小芽日记 · 家庭码</title>
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none';img-src data:;style-src 'unsafe-inline'">
<style>body{background:#fbf9f3;color:#213832;font:18px/1.6 system-ui,sans-serif;margin:5vh auto;max-width:650px;padding:16px}
h1{margin:0;font-size:32px}h1 span{color:#14634f}p{color:#486254}details{padding:16px 20px;background:white;margin:12px 0;border-radius:20px}
summary{font-weight:bold;color:#14634f;cursor:pointer;font-size:22px}code{display:block;background:#edf4ed;padding:12px;overflow-wrap:anywhere;user-select:all;font-size:15px;border-radius:10px}
img{width:360px;max-width:100%;margin:auto;display:block}strong{color:#874518}</style>
<h1>小芽日记 <span>· 家庭码</span></h1><p>点开要连接的家人。<strong>每个人只拿自己的码，请勿转发本页。</strong></p>
${cards.join('')}
<p>本页只保存在这台电脑。如果地址或凭证有变化，请重新生成。连接成功后可以关闭本页。</p></html>`
writeFileSync(process.argv[2]||'家庭码.html',html,{mode:0o600})
