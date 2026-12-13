// Optional preload for the local Node contract suites. Never persist URLs, headers or payloads.
const fs = require('node:fs')
const path = require('node:path')
const routes = fs.readFileSync(path.join(__dirname,'resources/http-63ff61a.txt'),'utf8')
  .trim().split(/\r?\n/).map(route => {
    const [method,url] = route.split(' ')
    return {route, method, parts:url.split('/'), variables:(url.match(/\{/g)||[]).length}
  }).sort((a,b) => a.variables-b.variables)
const test = path.basename(process.argv[1] || '')
if (/^[a-z-]+\.mjs$/.test(test) && process.env.TB_ROUTE_LOG) {
  const original = globalThis.fetch
  globalThis.fetch = async function (input, init) {
    const response = await original(input, init)
    const url = new URL(response.url)
    if (url.origin === 'http://127.0.0.1:8081') {
      const parts = url.pathname.split('/')
      const method = (init?.method || input.method || 'GET').toUpperCase()
      const found = routes.find(r => r.method === method && r.parts.length === parts.length &&
        r.parts.every((part,i) => part === parts[i] || (part.startsWith('{') && parts[i])))
      fs.appendFileSync(process.env.TB_ROUTE_LOG, [test,found?.route || 'UNMATCHED',response.status].join('\t')+'\n')
    }
    return response
  }
}
