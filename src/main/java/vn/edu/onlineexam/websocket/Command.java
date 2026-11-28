package vn.edu.onlineexam.websocket;

import com.fasterxml.jackson.core.*;
import java.io.IOException;
import java.util.*;

record Command(String type,String requestId,long examId) {
    private static final JsonFactory JSON=new JsonFactory();
    static Command parse(String text) throws IOException {
        try(var p=JSON.createParser(text)){
            if(p.nextToken()!=JsonToken.START_OBJECT) throw new IOException();
            var keys=new HashSet<String>();
            String type=null,id=null;
            long exam=0;
            while(p.nextToken()==JsonToken.FIELD_NAME){
                String key=p.currentName();
                if(!keys.add(key)) throw new IOException();
                var token=p.nextToken();
                switch(key){
                    case "version" -> {if(token!=JsonToken.VALUE_NUMBER_INT || p.getLongValue()!=1)throw new IOException();}
                    case "requestId" -> {if(token!=JsonToken.VALUE_STRING || !p.getText().matches("[A-Za-z0-9_-]{1,64}"))throw new IOException();id=p.getText();}
                    case "type" -> {if(token!=JsonToken.VALUE_STRING)throw new IOException();type=p.getText();}
                    case "examId" -> {if(token!=JsonToken.VALUE_NUMBER_INT || (exam=p.getLongValue())<1)throw new IOException();}
                    default -> throw new IOException();
                }
            }
            if(p.currentToken()!=JsonToken.END_OBJECT || p.nextToken()!=null || !keys.contains("version") || id==null || type==null
                || !Set.of("SUBSCRIBE","UNSUBSCRIBE","PING").contains(type) || type.equals("PING")!=(exam==0))throw new IOException();
            return new Command(type,id,exam);
        }
    }
}
