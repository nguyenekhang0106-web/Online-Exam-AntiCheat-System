const {chromium}=require('../target/mobile-camera-playwright/node_modules/playwright')
const assert=require('node:assert/strict')
const base='http://127.0.0.1:18718/online-exam/'
const password=process.env.V17_TEST_SECRET
assert(password && process.env.DB_URL.startsWith('jdbc:mysql://127.0.0.1:13718/ui_test?'))
const sql=q=>require('child_process').execFileSync('target/mysql-8.0.46-winx64/bin/mysql.exe',['--no-defaults','-h127.0.0.1','-P13718','-uroot','-BN','ui_test'],{input:q,encoding:'utf8'}).trim()
async function login(p,role){
 await p.goto(base+'login')
 const cookie=async()=> (await p.context().cookies()).find(x=>x.name==='JSESSIONID')?.value
 const before=await cookie()
 await p.fill('[name=email]',role+'@ui.example.invalid')
 await p.fill('[name=password]',password)
 await p.click('button.btn-primary')
 await p.waitForURL('**/'+role+'/account')
 assert(before && before!==await cookie())
}
async function main(){
 const browser=await chromium.launch({channel:'msedge'})
 try{
 for(const role of ['admin','teacher','student']){
 const p=await (await browser.newContext()).newPage()
 p.setDefaultTimeout(12000)
 await login(p,role)
 const req=p.request, path=base+role+'/account'
 const get=async route=>(await req.get(base+route,{maxRedirects:0})).status()
 const post=async csrf=>(await req.post(base+'logout',{form:{csrf},maxRedirects:0})).status()
 const form=p.locator('form[action$="/logout"]').first()
 for(const width of [390,1280]){
   await p.setViewportSize({width,height:844})
   assert(await form.count())
   assert(await p.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1))
 }
 const csrf=await form.locator('[name=csrf]').inputValue()
 assert.equal(await get('logout'),302)
 assert.equal(await post('bad'),403)
 assert.equal(await get('session/status'),204)
 assert.equal(await get(role==='student'?'admin/account':'student/account'),403)
 const other=await p.context().newPage()
 await other.goto(path)
 await form.evaluate(f=>f.requestSubmit())
 await p.waitForURL('**/login')
 await other.waitForURL('**/login?expired=1',{timeout:8000})
 assert.equal(await post(csrf),302)
 assert.equal(await get('session/status'),401)
 await p.goBack()
 await p.waitForURL(/login/)
 // Keep the full run within the ten-login production limit per peer.
 if(role==='student'){
   await login(p,role)
   await p.context().clearCookies()
   await form.evaluate(f=>f.requestSubmit())
   await p.waitForURL('**/login?expired=1')
 }
 console.log('PASS',role,'logout GET POST CSRF RBAC fixation tabs back expired 390/1280')
 await p.context().close()
 }
 const p=await (await browser.newContext()).newPage()
 await login(p,'student')
 sql("UPDATE login_sessions SET created_at=UTC_TIMESTAMP(3)-INTERVAL 1 HOUR,last_seen_at=UTC_TIMESTAMP(3)-INTERVAL 20 SECOND WHERE revoked_at IS NULL")
 const last=()=>sql("SELECT last_seen_at FROM login_sessions ORDER BY id DESC LIMIT 1")
 const before=last()
 assert.equal((await p.request.get(base+'session/status')).status(),204)
 assert.equal(last(),before)
 sql("UPDATE login_sessions SET created_at=UTC_TIMESTAMP(3)-INTERVAL 1 HOUR,last_seen_at=UTC_TIMESTAMP(3)-INTERVAL 31 MINUTE WHERE revoked_at IS NULL")
 await p.evaluate(()=>window.dispatchEvent(new Event('focus')))
 await p.waitForURL('**/login?expired=1')
 console.log('PASS idle and focus')
 await login(p,'student')
 await p.goto(base+'student/attempts?action=start&exam=3&focus=1')
 await p.click('button[value=start]')
 await p.waitForSelector('form.answer')
 for(let i=1;i<=5;i++){
    await p.locator('form.answer [name=option]').first().check()
    if(i===5){
      await p.locator('[data-managed-audio]:visible [data-audio-play]').click()
      await p.waitForFunction(()=>document.querySelector('audio').currentTime>0.2)
    }
    await p.click('[data-advance]')
    await p.waitForSelector('[data-question-order="'+(i+1)+'"]')
 }
 const take=p.url()
 const snapshot=()=>sql("SELECT id,current_position,deadline_at,status,(SELECT COUNT(*) FROM attempt_audio_plays WHERE attempt_id=t.id),(SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id=t.id),(SELECT COUNT(*) FROM attempt_answers a JOIN attempt_questions q ON q.id=a.attempt_question_id WHERE q.attempt_id=t.id) FROM exam_attempts t WHERE exam_id=3")
 const original=snapshot()
 sql('UPDATE login_sessions SET revoked_at=UTC_TIMESTAMP(3) WHERE revoked_at IS NULL')
 await p.evaluate(()=>fetch('attempts',{headers:{Accept:'application/json'}}))
 await p.waitForURL('**/login?expired=1')
 await login(p,'student')
 await p.goto(take)
 await p.waitForSelector('[data-question-order="6"]')
 assert.equal(snapshot(),original)
 console.log('PASS revocation AJAX and sequential restore',original)
 sql('UPDATE login_sessions SET revoked_at=UTC_TIMESTAMP(3) WHERE revoked_at IS NULL')
 await p.waitForURL('**/login?expired=1',{timeout:71000})
 console.log('PASS periodic expiry')
 const second=await (await browser.newContext()).newPage()
 await login(p,'teacher')
 await login(second,'teacher')
 await second.goto(base+'teacher/profile')
 const csrf=await second.locator('input[name=csrf]').first().inputValue()
 const next=require('crypto').randomUUID()
 const changed=await second.request.post(base+'teacher/profile',{maxRedirects:0,form:{csrf,action:'password',currentPassword:password,newPassword:next,confirmPassword:next}})
 assert.equal(changed.status(),303)
 assert.equal((await second.request.get(base+'session/status')).status(),204)
 assert.equal((await p.request.get(base+'session/status')).status(),401)
 console.log('PASS password change revoked other session only')
 }finally{await browser.close()}
}
main().catch(e=>{console.error(e.stack);process.exitCode=1})
