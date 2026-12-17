const {chromium}=require('../target/mobile-camera-playwright/node_modules/playwright');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');
const crypto=require('node:crypto');
const base='http://127.0.0.1:18718/online-exam/';
const password=process.env.V17_TEST_SECRET;
assert(password && (process.argv[2] === "seed" || process.env.DB_URL?.startsWith('jdbc:mysql://127.0.0.1:13718/ui_test?')))
if (process.argv[2] === 'seed') {
  const salt=crypto.randomBytes(16);
  const hash=['pbkdf2-sha256',600000,salt.toString('base64'),crypto.pbkdf2Sync(password,salt,600000,32,'sha256').toString('base64')].join('$');
  for(const role of ['admin','teacher','student'])
    console.log("INSERT INTO users (user_code,full_name,email,password_hash) VALUES ('DEV_"+role.toUpperCase()+"','UI "+role+"','"+role+"@ui.example.invalid','"+hash+"');");
  process.exit(0);
}
const modes=[
  [3,1,false,1,false,false,false],[4,5,true,2,true,true,true],
  [5,10,false,0,true,true,true],[6,20,false,3,true,false,true],
  [7,7,false,4,true,true,false],[8,0,true,0,true,true,true],[9,5,false,0,false,true,true]
];
if (process.argv[2]==='media') {
  const dir=path.join(process.argv[3],'private','question-media');
  fs.mkdirSync(dir,{recursive:true});
  const audio=(seconds,hz)=>{
    const b=Buffer.alloc(44+16000*2*seconds);
    b.write('RIFF',0);b.writeUInt32LE(b.length-8,4);b.write('WAVEfmt ',8);
    b.writeUInt32LE(16,16);b.writeUInt16LE(1,20);b.writeUInt16LE(1,22);
    b.writeUInt32LE(16000,24);b.writeUInt32LE(32000,28);b.writeUInt16LE(2,32);b.writeUInt16LE(16,34);
    b.write('data',36);b.writeUInt32LE(b.length-44,40);
    for(let i=0;i<(b.length-44)/2;i++)b.writeInt16LE(Math.round(1024*Math.sin(2*Math.PI*hz*i/16000)),44+i*2);
    return b;
  };
  const clips=[audio(9,440),audio(15,330)];
  const keys=[crypto.randomUUID(),crypto.randomUUID()];
  const sql=["INSERT INTO users (user_code,full_name,email,password_hash) SELECT 'V16_STUDENT_2','V16 Fixture 2','student2@ui.example.invalid',password_hash FROM users WHERE id=3; SET @second=LAST_INSERT_ID(); INSERT INTO user_roles(user_id,role_id,assigned_at) SELECT @second,id,UTC_TIMESTAMP(3) FROM roles WHERE role_code='STUDENT';"];
  for(const [id,size,group,limit,pause,seek,speed] of modes){
    const policy={experience:{page_size:size,keep_audio_groups:+group,listen_limit:limit,pause_allowed:+pause,seek_allowed:+seek,speed_allowed:+speed}};
    sql.push("INSERT INTO exams(id,subject_id,created_by,title,duration_minutes,max_attempts,pass_percentage,policy_snapshot_json,status,published_at,result_release_mode) SELECT "+id+",subject_id,created_by,'V16 fixture "+id+"',45,2,50,'"+JSON.stringify(policy)+"','PUBLISHED',UTC_TIMESTAMP(3),'IMMEDIATE' FROM exams WHERE id=1;");
    sql.push("INSERT INTO exam_public_assignments(exam_id,opens_at,closes_at,assigned_by) VALUES("+id+",UTC_TIMESTAMP(3)-INTERVAL 1 MINUTE,UTC_TIMESTAMP(3)+INTERVAL 1 DAY,2);");
  }
  for(let i=1;i<=23;i++){
    const title=(i>=5&&i<=7?'[[LISTENING:5-7]]\n':'')+'Câu thử '+i;
    sql.push("INSERT INTO questions(bank_id,topic_id,author_id,question_type,difficulty,status) SELECT bank_id,topic_id,author_id,question_type,difficulty,'PUBLISHED' FROM questions WHERE id=1; SET @q=LAST_INSERT_ID();");
    sql.push("INSERT INTO question_versions(question_id,version_no,content,default_points,created_by) SELECT @q,1,'"+title+"',1,created_by FROM question_versions WHERE id=1; SET @v=LAST_INSERT_ID();");
    sql.push("INSERT INTO question_version_options(question_version_id,option_content,is_correct,display_order) SELECT @v,option_content,is_correct,display_order FROM question_version_options WHERE question_version_id=1;");
    sql.push("INSERT INTO exam_questions(exam_id,question_version_id,fixed_order,points) SELECT id,@v,"+i+",1 FROM exams WHERE id BETWEEN 3 AND 9;");
    if(i===5 || i===8 || i===9){
      const n=i===5?0:1, b=clips[n], key=keys[n];
      if(i!==9)fs.writeFileSync(path.join(dir,key),b);
      sql.push("INSERT INTO question_attachments(question_version_id,storage_key,original_filename,media_type,size_bytes,sha256) VALUES(@v,'question-media/"+key+"','clip.wav','audio/wav',"+b.length+",'"+crypto.createHash('sha256').update(b).digest('hex')+"');");
    }
  }
  sql.push("INSERT INTO exams(id,subject_id,created_by,title,duration_minutes,max_attempts,pass_percentage,policy_snapshot_json,status,published_at,result_release_mode) SELECT 10,subject_id,created_by,'V16 S3 signing fixture',45,2,50,policy_snapshot_json,'PUBLISHED',UTC_TIMESTAMP(3),'IMMEDIATE' FROM exams WHERE id=3;");
  sql.push("INSERT INTO exam_public_assignments(exam_id,opens_at,closes_at,assigned_by) VALUES(10,UTC_TIMESTAMP(3)-INTERVAL 1 MINUTE,UTC_TIMESTAMP(3)+INTERVAL 1 DAY,2);");
  sql.push("INSERT INTO exam_questions(exam_id,question_version_id,fixed_order,points) VALUES(10,@v,1,1);");
  sql.push("UPDATE exams SET answer_release_mode='AFTER_ATTEMPTS_EXHAUSTED_OR_CLOSE', policy_snapshot_json=JSON_SET(policy_snapshot_json,'$.experience.sequential',1,'$.experience.review',1,'$.experience.explanations',1) WHERE id=3; INSERT INTO exam_question_explanations SELECT id,'Private explanation' FROM exam_questions WHERE exam_id=3;");
  console.log(sql.join('\n'));
  process.exit(0);
}
const images='target/v16-screenshots';
const nav='[data-exam-page-status]';
const buttons=page=>page.locator('[data-managed-audio]:visible [data-audio-play]');
async function login(page,role,user=role){
  await page.goto(base+'login');
  await page.locator('input[name=email]').fill(user+'@ui.example.invalid');
  await page.locator('input[name=password]').fill(password);
  await Promise.all([page.waitForURL('**/'+role+'/account'),page.getByRole('button',{name:'Đăng nhập',exact:true}).click()]);
}
async function start(page,exam){
  await page.goto(base+'student/attempts?action=start&exam='+exam+'&focus=1');
  assert.ok(await page.getByText('Chính sách phát Audio',{exact:true}).isVisible());
  await page.locator('button[value=start]').click();
  await page.waitForURL(u=>u.searchParams.get('action')==='take');
  await page.locator('form.answer:visible').first().waitFor();
}
async function jump(page,number){
  const n=page.locator('.exam-navigator');
  if(!(await n.getAttribute('open')) && !(await n.evaluate(e=>e.open)))await n.locator('summary').click();
  await n.locator('.q-pill').filter({hasText:new RegExp('^'+number+'$')}).click();
  await page.locator(`form.answer[data-question-order="${number}"]:visible`).waitFor();
}
async function api(page,attachment){
  const csrf=await page.locator('form.answer').first().locator('[name=csrf]').inputValue();
  const id=new URL(page.url()).searchParams.get('id');
  return async (operation,extra={})=>page.request.post(base+'student/attempts',{form:{action:'audio-play',id,csrf,attachment,operation,...extra}});
}
function media(page,attachment,token){
  const url=new URL(page.url());
  url.search=new URLSearchParams({action:'media',id:url.searchParams.get('id'),attachment,...(token?{play:token}:{})});
  return url.href;
}
async function submit(page){
  await page.locator('#confirm').click();
  await page.locator('button[value=submit]:visible').first().click();
  await page.waitForURL(u=>u.pathname.endsWith('/student/attempts')&&!u.searchParams.has('action'));
}
async function main(){
 const browser=await chromium.launch({channel:'msedge',headless:true})
 try{
 const page=await browser.newPage({viewport:{width:1280,height:900}})
 page.setDefaultTimeout(18000);page.on('response',r=>{if(r.request().resourceType()==='document')console.log(r.status(),new URL(r.url()).pathname)})
 const errors=[];page.on('pageerror',e=>{errors.push(e.message);console.log('JS',e.message)})
 page.on('response',r=>{if(r.status()>=400)console.log(r.status(),new URL(r.url()).pathname)})
 await login(page,'student')
 if(process.env.V16_TEST_PHASE==='rollback'){
    await page.goto(base+'student/attempts?action=start&exam=1&focus=1')
    await page.locator('button[value=start]').click()
    await page.locator('form.answer').first().waitFor()
    assert.equal(await page.locator('form.answer').count(),1)
    await submit(page)
    console.log('PASS V16 WAR on V17 schema before V17 content')
    return
 }
 await start(page,3)
 const paper=page.locator('form.answer')
 assert.equal(await paper.count(),1)
 assert(!(await page.content()).includes('Câu thử 2<'))
 const payload=await paper.evaluate(f=>Object.fromEntries(new FormData(f)))
 payload.action='advance'
 payload.skip='yes'
 const send=()=>page.request.post(base+'student/attempts',{form:payload,headers:{Accept:'application/json'}})
 const pair=await Promise.all([send(),send()])
 assert.equal(pair.filter(r=>r.ok()).length,1)
 payload.action='save'
 assert(!(await send()).ok())
 await page.reload()
 await page.locator('[data-question-order="2"]').waitFor()
 console.log('PASS atomic advance, replay rejection, cursor recovery')
 let dropped=0
 const loseResponse=async route=>{
   if(new URLSearchParams(route.request().postData()).get('action')!=='advance')return route.continue()
   const saved=await route.fetch()
   assert.equal(saved.status(),200)
   dropped++
   await route.abort('connectionreset')
 }
 for(let i=2;i<=7;i++){
   if(i===3)await page.route('**/student/attempts',loseResponse)
   await paper.locator('[name=option]').first().check()
   if(i>=5){
     const clip=paper.locator('.exam-audio')
     assert.equal(await clip.count(),1)
     assert(await clip.evaluate(node=>{
       const form=node.closest('form.answer')
       return form.querySelector('.question-stem').getBoundingClientRect().bottom<=node.getBoundingClientRect().top &&
           node.getBoundingClientRect().bottom<=form.querySelector('.option-list').getBoundingClientRect().top
     }))
   }
   if(i===5){
     assert(await paper.locator('audio').evaluate(a=>a.paused && !a.hasAttribute('src')))
     await buttons(page).click()
     await page.waitForFunction(()=>document.querySelector('audio').currentTime>0.2)
     await page.evaluate(()=>{window.clip=document.querySelector('audio');window.clipStart=clip.currentTime})
     assert.equal(await paper.locator('[data-audio-count]').innerText(),'Còn 0/1 lượt')
   }
   await page.locator('[data-advance]').click()
   await page.locator('[data-question-order="'+(i+1)+'"]').waitFor()
   if(i===3){
      await page.unroute('**/student/attempts',loseResponse)
      assert.equal(dropped,1)
      console.log('PASS lost advance response, cursor synchronized without replay')
   }
   if(i===5||i===6)assert(await page.evaluate(()=>window.clip===document.querySelector('audio')&&!window.clip.paused&&clip.currentTime>=clipStart))
 }
 assert(await page.evaluate(()=>clip.paused && !clip.isConnected && document.querySelector('audio').paused))
 console.log('PASS sequential inline audio, continuity, no autoplay on next group')
 await submit(page)
 await page.locator('a[href*="action=review"]').first().click()
 assert.equal(await page.locator('[data-response]').count(),23)
 assert(!(await page.content()).includes('Private explanation'))
 console.log('PASS review withheld')
 await start(page,3)
 await submit(page)
 await page.locator('a[href*="action=review"]').first().click()
 assert((await page.content()).includes('Tạm hoãn'))
 console.log('PASS cross-exam conflict')
 const teacher=await browser.newPage();await login(teacher,'teacher')
 for(const route of ['teacher/exams?action=new','teacher/exams?id=3']){
   assert.equal((await teacher.goto(base+route)).status(),200)
 }
 console.log('PASS teacher forms')
 const sql=query=>{
   const run=require('node:child_process').spawnSync('target/mysql-8.0.46-winx64/bin/mysql.exe',['--no-defaults','-h127.0.0.1','-P13718','-uroot','-BN','ui_test'],{input:query,encoding:'utf8'})
   assert.equal(run.status,0,run.stderr)
   return run.stdout.trim()
 }
 assert.equal(sql("select count(*) from attempt_audio_plays where attempt_id in (select id from exam_attempts where exam_id=3)"),'1')
 assert.equal(sql("select count(*) from proctoring_warnings where attempt_id in (select id from exam_attempts where exam_id=3)"),'0')
 const reviewUrl=page.url()
 const aid=new URL(reviewUrl).searchParams.get('id')
 const audioId=sql('SELECT a.id FROM question_attachments a JOIN exam_questions x ON x.question_version_id=a.question_version_id WHERE x.exam_id=3 AND x.fixed_order=5')
 const sound=base+'student/attempts?action=review-media&id='+aid+'&attachment='+audioId
 assert([403,404].includes((await page.request.get(sound)).status()))
 const foreign=await browser.newPage()
 await login(foreign,'student','student2')
 assert([403,404].includes((await foreign.request.get(reviewUrl)).status()))
 assert([403,404].includes((await teacher.request.get(reviewUrl)).status()))
 await start(page,4)
 assert.equal(await page.locator('form.answer').count(),23)
 await jump(page,12)
 await jump(page,1)
 await submit(page)
 console.log('PASS FREE jump and return')
 sql("UPDATE exams SET status='CLOSED' WHERE id BETWEEN 4 AND 10")
 sql("UPDATE exam_question_explanations SET explanation='Private explanation <script>window.badReview=true</script>'")
 async function verify(mode,show){
    sql("UPDATE exams SET answer_release_mode='"+mode+"' WHERE id=3")
    const r=await page.goto(reviewUrl)
    assert.equal(r.status(),200)
    assert.match(r.headers()['cache-control'],/no-store/)
    const html=await r.text()
    assert(!html.includes('<script>window.badReview'))
    if(show)assert(html.includes('&lt;script&gt;window.badReview'))
    for(const flag of ['Private explanation','Đáp án đúng','value="wrong"']) assert.equal(html.includes(flag),show,mode+' '+flag)
    console.log('PASS review',mode,show)
 }
 await verify('NEVER',false)
 await verify('AFTER_SUBMIT',true)
 assert.equal((await page.request.get(sound)).status(),200)
 assert.equal(sql("SELECT COUNT(*) FROM attempt_audio_plays WHERE attempt_id="+aid),'0')
 await page.selectOption('#review-filter','blank')
 assert.equal(await page.locator('[data-response]:visible').count(),1)
 assert.equal(await page.locator('[data-jump]:not([hidden])').count(),23)
 await page.locator('#rv-next').click()
 assert.equal(await page.locator('[data-jump][aria-current]').innerText(),'2')
 await page.selectOption('#review-filter','right')
 assert.equal(await page.locator('[data-response]:visible').count(),0)
 assert(await page.locator('#rv-empty').isVisible())
 console.log('PASS review media authorization, independent play count, filters, no-store, HTML escaping')
 await verify('AFTER_ATTEMPTS_EXHAUSTED',true)
 await verify('AFTER_ATTEMPTS_EXHAUSTED_OR_CLOSE',true)
 await verify('AFTER_CLOSE',false)
 await verify('MANUAL',false)
 await teacher.reload()
 const release=teacher.locator('form:has([name=confirmRelease])')
 const fields=await release.evaluate(f=>Object.fromEntries(new FormData(f)))
 const pub=form=>teacher.request.post(base+'teacher/exams',{form:{action:'publishAnswers',confirmRelease:'yes',...form},maxRedirects:0})
 assert.equal((await pub({...fields,csrf:'bad'})).status(),403)
 assert.equal((await pub(fields)).status(),303)
 assert.equal((await pub(fields)).status(),303)
 assert.equal(sql("SELECT COUNT(*) FROM exam_answer_publications WHERE exam_id=3"),'1')
 await verify('MANUAL',true)
 sql("UPDATE exam_public_assignments SET closes_at=UTC_TIMESTAMP(3)-INTERVAL 1 SECOND WHERE exam_id=3")
 await verify('AFTER_CLOSE',true)
 for(const width of [390,1280]){
    await page.setViewportSize({width,height:850})
    await page.emulateMedia({colorScheme:width===390?'dark':'light'})
    assert(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1),'overflow '+width)
    await page.screenshot({path:'target/v17-review-'+width+'.png'})
 }
 console.log('PASS review responsive')
 const csrf=await teacher.locator('input[name=csrf]').first().inputValue()
 let id,stamp
 async function mutation(action,values={}){
    const response=await teacher.request.post(base+'teacher/exams',{headers:{'X-Partial-Update':'exam-form'},form:{csrf,action,...(id?{id,stamp}:{}),...values}})
    assert.equal(response.status(),200,action)
    const saved=await response.json()
    id=saved.examId; stamp=saved.stamp
    if(stamp==='0')stamp=sql('select version_stamp from exams where id='+id)
 }
 await mutation('create',{subject:'1',title:'V17 strict',duration:'45',attempts:'2',pass:'0',mode:'FIXED',scorePolicy:'HIGHEST',resultRelease:'IMMEDIATE',
   answerRelease:'AFTER_ATTEMPTS_EXHAUSTED_OR_CLOSE',navigation:'SEQUENTIAL',pageSize:'1',listenLimit:'1',audioPaging:'FIXED',audioPause:'DENY',audioSeek:'DENY',audioSpeed:'DENY',review:'on',explanations:'on',instructions:'V17 test only'})
 const versions=sql("SELECT question_version_id FROM exam_questions WHERE exam_id=3 ORDER BY fixed_order LIMIT 8").split(/\s+/)
 for(const [i,version] of versions.entries())await mutation('add',{version,position:i+1,points:'1.00'})
 await mutation('explain',{version:versions[0],explanation:'V17 <script>throw 1</script>'})
 await mutation('customizePolicy',{focus:'on',tabs:'0',fullscreen:'on',exits:'0',paste:'on',policyName:'V17 test'})
 const modes=Object.fromEntries(['WINDOW_BLUR','COPY_ATTEMPT','CUT_ATTEMPT','PASTE_ATTEMPT','KEYBOARD_SHORTCUT','PAGE_RELOAD','CONCURRENT_TAB_DETECTED','CONCURRENT_SESSION_DETECTED'].map(code=>['mode_'+code,'OFFICIAL']))
 await mutation('enforcement',{enforced:'on',limit:'6',penalty:'0',reloadWarningAt:'2',mode_NO_FACE:'OFF',mode_MULTIPLE_FACES:'OFF',...modes})
 await mutation('webcam',{cameraMode:'OFF',noFaceSeconds:'5',manyFaceSeconds:'3'})
 await mutation('PUBLISHED')
 await mutation('assign',{scope:'PUBLIC',target:id,limit:2,confirmOverlap:'yes',opens:new Date(Date.now()-60000).toISOString().slice(0,23),closes:new Date(Date.now()+86400000).toISOString().slice(0,23)})
 await page.setViewportSize({width:390,height:844})
 await start(page,id)
 assert.equal(await page.locator('video').count(),0)
 const attempt=new URL(page.url()).searchParams.get('id')
 const client=await page.evaluate(()=>window.examClient.client)
 const body=await paper.evaluate(f=>Object.fromEntries(new FormData(f)))
 const unauthorized=await page.request.post(base+'student/attempts',{form:{...body,client:crypto.randomUUID()},headers:{Accept:'application/json'}})
 assert(!unauthorized.ok())
 await paper.locator('[name=option]').first().check()
 await page.locator('[data-advance]').click()
 await page.locator('[data-question-order="2"]').waitFor()
 assert.equal(await paper.locator('[name=client]').inputValue(),client)
 assert.equal(sql('SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id='+attempt),'0')
 console.log('PASS strict draft creation, guarded advance, client lease')
 for(let i=0;i<7;i++){
    const event=await page.request.post(base+'student/proctoring/events',{headers:{'X-Exam-Client':client},form:{csrf:body.csrf,attempt,key:crypto.randomUUID(),code:'PAGE_RELOAD',occurred:new Date().toISOString()}})
    assert(event.ok(),'event '+event.status())
    assert.equal(sql('SELECT COUNT(*) FROM proctoring_warnings WHERE attempt_id='+attempt),String(i))
 }
 assert.equal(sql('SELECT status FROM exam_attempts WHERE id='+attempt),'FORCED_SUBMITTED')
 console.log('PASS sixth warning forced submission')
 await start(page,id)
 const last=new URL(page.url()).searchParams.get('id')
 sql('UPDATE exam_attempts SET started_at=UTC_TIMESTAMP(3)-INTERVAL 1 HOUR, deadline_at=UTC_TIMESTAMP(3)-INTERVAL 1 SECOND WHERE id='+last)
 await page.locator('#timeout').evaluate(f=>f.requestSubmit())
 await page.waitForURL(u=>u.pathname.endsWith('/student/attempts')&&!u.searchParams.has('action'))
 assert.equal(sql('SELECT status FROM exam_attempts WHERE id='+last),'AUTO_SUBMITTED')
 assert.deepEqual(errors,[])
 console.log('PASS timeout')

 }finally{await browser.close()}
}
main().catch(e=>{console.error(e.stack);process.exitCode=1})
