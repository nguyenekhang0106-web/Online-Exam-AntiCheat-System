<%@ page contentType="text/html; charset=UTF-8" import="java.util.Map,static vn.edu.onlineexam.util.Html.escape" %>
<% for(var error:((Map<String,String>)request.getAttribute("createErrors")).entrySet()){ %>
<p data-field-error="<%=escape(error.getKey())%>"><%=escape(error.getValue())%></p>
<% } %>
