// Run only when assembling a distributable. No dependency downloads on the family computer.
import {build} from 'esbuild'
import {readFileSync,writeFileSync,existsSync,readdirSync,mkdirSync} from 'node:fs'
import path from 'node:path'
import {fileURLToPath} from 'node:url'
const base=path.dirname(fileURLToPath(import.meta.url))
const out=path.resolve(process.argv[2])
mkdirSync(out,{recursive:true})
const {metafile}=await build({
    absWorkingDir:base,
    stdin:{contents:"module.exports={certificates:require('selfsigned'),qr:require('qrcode')}",resolveDir:base},
    bundle:true,platform:'node',target:'node24',metafile:true,format:'cjs',legalComments:'inline',
    outfile:path.join(out,'libs.cjs')
})
const names=new Map()
for(const input of Object.keys(metafile.inputs)){
    if(!input.startsWith('node_modules/'))continue
    const m=input.match(/^(.*node_modules\/(?:@[^/]+\/)?[^/]+)/)
    if(!m)throw Error(input)
    const root=path.join(base,m[1])
    const pkg=JSON.parse(readFileSync(path.join(root,'package.json'),'utf8'))
    const entry=pkg.name+' '+pkg.version+' ('+pkg.license+')'
    if(names.has(entry))continue
    const contents=readdirSync(root).filter(n=>/^(licen[cs]e|notice|copyright)(\..*)?$/i.test(n))
        .map(n=>readFileSync(path.join(root,n),'utf8'))
    if(!contents.length && existsSync(path.join(root,'README.md'))) {
        const readme=readFileSync(path.join(root,'README.md'),'utf8')
        const pos=readme.search(/^#+ (?:License|Copyright)\b/im)
        if(pos>=0)contents.push(readme.slice(pos))
    }
    if(!contents.length)throw Error('Missing attribution: '+entry)
    names.set(entry,contents.join('\n'))
}
writeFileSync(path.join(out,'THIRD-PARTY-NOTICES.txt'),Array.from(names.keys()).sort().map(k=>k+'\n\n'+names.get(k)).join('\n\n------\n\n'))
console.log(names.size+' libraries')
