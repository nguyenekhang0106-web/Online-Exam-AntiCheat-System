package vn.edu.onlineexam.dao;

import java.sql.*;
import java.util.*;
import vn.edu.onlineexam.model.QuestionCatalog.*;
import vn.edu.onlineexam.model.QuestionCatalog.Module;

public final class QuestionDao extends QuestionCatalogDao {
    private static final String META="q.id,q.bank_id,q.topic_id,q.author_id,q.question_type,q.difficulty,q.status,b.subject_id,b.bank_name,s.subject_code,s.subject_name,t.topic_code,t.topic_name,u.full_name AS author_name,q.created_at,q.updated_at";
    private static final String FROM=" FROM questions q JOIN question_banks b ON b.id=q.bank_id JOIN subjects s ON s.id=b.subject_id JOIN users u ON u.id=q.author_id LEFT JOIN topics t ON t.id=q.topic_id";
    private static final String LATEST=" LEFT JOIN question_versions v ON v.id=(SELECT vv.id FROM question_versions vv WHERE vv.question_id=q.id ORDER BY vv.version_no DESC LIMIT 1)";
    private String select(boolean authoring){
        return "SELECT "+META+(authoring?",v.content AS label,v.explanation,v.default_points,v.id AS version_id,v.version_no":",CONCAT('Câu hỏi #',q.id) AS label")+FROM+(authoring?LATEST:"");
    }
    public List<Map<String,Object>> choices(Connection c,Long owner)throws SQLException{
        String sql="SELECT s.subject_code,t.topic_code,b.bank_name,";
        if(owner==null)return rows(c,sql+"CONCAT('Câu hỏi #',q.id) AS suggestion"+FROM+" ORDER BY s.subject_code,q.id");
        return rows(c,sql+"LEFT(v.content,200) AS suggestion"+FROM+LATEST+" WHERE b.owner_id=? ORDER BY s.subject_code,q.id",owner);
    }
    public Page list(Connection c,Filter f,Long owner)throws SQLException{
        // The admin projection deliberately excludes the version and option tables.
        String projection=owner==null?select(false):"SELECT "+META+",LEFT(v.content,300) AS label"+FROM+LATEST;
        var q=new Search(projection);if(owner!=null)q.and("b.owner_id=?",owner);
        if(f.subject()>0)q.and("b.subject_id=?",f.subject());if(f.bank()>0)q.and("q.bank_id=?",f.bank());if(f.topic()>0)q.and("q.topic_id=?",f.topic());
        if(!f.state().isEmpty())q.and("q.status=?",f.state());if(!f.type().isEmpty())q.and("q.question_type=?",f.type());
        if(!f.difficulty().isEmpty())q.and("q.difficulty=?",f.difficulty());
        if(!f.subjectCode().isEmpty())q.and("s.subject_code=?",f.subjectCode());
        if(!f.topicCode().isEmpty())q.and("t.topic_code=?",f.topicCode());
        if(owner==null)q.term(f.term(),"b.bank_name","CONCAT('Câu hỏi #',q.id)");else q.term(f.term(),"v.content","b.bank_name");
        return q.page(c,f,f.sort().equals("name")?"b.bank_name":"q.id","q.id");
    }
    public Map<String,Object> detail(Connection c,long id,Long owner)throws SQLException{
        return owner==null?one(c,select(false)+" WHERE q.id=?",id):one(c,select(true)+" WHERE q.id=? AND b.owner_id=?",id,owner);
    }
    public List<Answer> options(Connection c,long version)throws SQLException{
        var answers=new ArrayList<Answer>();
        try(var p=c.prepareStatement("SELECT option_content,is_correct FROM question_version_options WHERE question_version_id=? ORDER BY display_order")){
            p.setLong(1,version);try(var r=p.executeQuery()){while(r.next())answers.add(new Answer(r.getString(1),r.getBoolean(2)));}
        }
        return List.copyOf(answers);
    }
    public void lock(Connection c,long id)throws SQLException{one(c,"SELECT id FROM questions WHERE id=? FOR UPDATE",id);}
    public record SaveReceipt(long questionId, boolean create) {}
    public void lockAuthor(Connection c,long actor)throws SQLException {
        one(c,"SELECT id FROM users WHERE id=? FOR UPDATE",actor);
    }
    public Optional<SaveReceipt> saveReceipt(Connection c,long actor,String key)throws SQLException {
        var receipts=rows(c,"""
            SELECT q.id,l.action_code
            FROM audit_logs l JOIN questions q ON q.id=l.target_id
            JOIN question_banks b ON b.id=q.bank_id
            WHERE l.actor_user_id=? AND b.owner_id=? AND l.target_type='questions'
              AND l.action_code IN ('QUESTION_CREATE','QUESTION_REVISE')
              AND JSON_UNQUOTE(JSON_EXTRACT(l.detail_json,'$.saveKey'))=?
            ORDER BY l.id DESC LIMIT 1
            """,actor,actor,key);
        return receipts.stream().findFirst().map(row -> new SaveReceipt(
            ((Number)row.get("id")).longValue(),"QUESTION_CREATE".equals(row.get("action_code"))));
    }
    public void auditSave(Connection c,long actor,long id,boolean create,String key)throws SQLException {
        String action=create?"QUESTION_CREATE":"QUESTION_REVISE";
        if(key==null) {
            audit(c,Module.questions,actor,id,action);
            return;
        }
        update(c,"""
            INSERT INTO audit_logs(actor_user_id,target_type,target_id,action_code,detail_json)
            VALUES(?,'questions',?,?,JSON_OBJECT('saveKey',?))
            """,actor,id,action,key);
    }
    public boolean used(Connection c,long id)throws SQLException{
        return exists(c,"SELECT 1 FROM question_versions v JOIN exam_questions e ON e.question_version_id=v.id WHERE v.question_id=? LIMIT 1",id);
    }
    public boolean attachments(Connection c,long version)throws SQLException{
        return exists(c,"SELECT 1 FROM question_attachments WHERE question_version_id=? AND (option_id IS NOT NULL OR storage_key NOT LIKE 'question-media/%') LIMIT 1",version);
    }
    public void attach(Connection c,long version,vn.edu.onlineexam.service.QuestionMedia.Stored media)throws SQLException{
        update(c,"INSERT INTO question_attachments(question_version_id,storage_key,original_filename,media_type,size_bytes,sha256) VALUES(?,?,?,?,?,?)",
            version,media.key(),media.filename(),media.type(),media.size(),media.hash());
    }
    public boolean referencesMedia(Connection c,String key)throws SQLException{
        return exists(c,"SELECT 1 FROM question_attachments WHERE storage_key=? LIMIT 1",key);
    }
    public void carryMedia(Connection c,long from,long to,boolean image,boolean audio)throws SQLException{
        update(c,"""
            INSERT INTO question_attachments(question_version_id,storage_key,original_filename,media_type,size_bytes,sha256)
            SELECT ?,storage_key,original_filename,media_type,size_bytes,sha256 FROM question_attachments
            WHERE question_version_id=? AND option_id IS NULL AND storage_key LIKE 'question-media/%'
            AND ((? AND media_type LIKE 'image/%') OR (? AND media_type LIKE 'audio/%'))
            """,to,from,image,audio);
    }
    public List<Map<String,Object>> media(Connection c,long version)throws SQLException{
        return rows(c,"SELECT id,media_type,original_filename FROM question_attachments WHERE question_version_id=? AND option_id IS NULL AND storage_key LIKE 'question-media/%' ORDER BY id",version);
    }
    public Map<String,Object> mediaFile(Connection c,long version,long attachment)throws SQLException{
        return one(c,"SELECT storage_key,media_type,size_bytes FROM question_attachments WHERE question_version_id=? AND id=? AND option_id IS NULL AND storage_key LIKE 'question-media/%'",version,attachment);
    }
    public long save(Connection c,long id,long actor,Draft d,int number)throws SQLException{
        Long topic=d.topic()==0?null:d.topic();
        if(id==0)id=insert(c,"INSERT INTO questions(bank_id,topic_id,author_id,question_type,difficulty) VALUES(?,?,?,?,?)",d.bank(),topic,actor,d.type(),d.difficulty());
        else update(c,"UPDATE questions SET topic_id=?,question_type=?,difficulty=? WHERE id=?",topic,d.type(),d.difficulty(),id);
        long version=insert(c,"INSERT INTO question_versions(question_id,version_no,content,explanation,default_points,created_by) VALUES(?,?,?,?,?,?)",
                id,number,d.content(),d.explanation(),d.points(),actor);
        try(var p=c.prepareStatement("INSERT INTO question_version_options(question_version_id,option_content,is_correct,display_order) VALUES(?,?,?,?)")){
            int order=0;for(var a:d.options()){p.setLong(1,version);p.setString(2,a.text());p.setBoolean(3,a.correct());p.setInt(4,order++);p.addBatch();}p.executeBatch();
        }
        return id;
    }
    public void status(Connection c,long id,String next)throws SQLException{update(c,"UPDATE questions SET status=? WHERE id=?",next,id);}
}
