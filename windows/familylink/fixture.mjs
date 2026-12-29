// A private, short-lived instance of the real SQLite service. Only used from tests.
import {once} from 'node:events'
import {mkdtempSync,rmSync} from 'node:fs'
import {tmpdir} from 'node:os'
import {join} from 'node:path'
import {createApp,family} from '../../server/app.mjs'
import {listen,certificate} from '../network.mjs'
const dir=mkdtempSync(join(tmpdir(),'dami-link-only-test-'))
try{
  const identity=family(dir)
  // This address appears only in the test certificate. No traffic is sent to it.
  const {cert,key}=await certificate(dir,'100.80.80.8')
  const serve=createApp(dir,{cert,key})
  await listen(serve,'127.0.0.1',0)
  if(process.env.LINK_TEST_PIPE!=='disposable'||process.stdout.isTTY)throw Error('Run with the disposable test fixture')
  process.stdout.write(JSON.stringify({identity,cert,port:serve.address().port})+'\n')
  process.stdin.resume()
  await once(process.stdin,'end')
  serve.close();serve.closeAllConnections()
  await once(serve,'close')
}finally{rmSync(dir,{recursive:true,force:true})}
