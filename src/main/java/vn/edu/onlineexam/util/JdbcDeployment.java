package vn.edu.onlineexam.util;

import com.mysql.cj.jdbc.AbandonedConnectionCleanupThread;
import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.annotation.WebListener;
import java.sql.DriverManager;
import java.sql.SQLException;

/** DriverManager discovers service providers once per JVM, including across Tomcat reloads. */
@WebListener
public final class JdbcDeployment implements ServletContextListener {
    public void contextInitialized(ServletContextEvent event){
        try{Class.forName("com.mysql.cj.jdbc.Driver",true,getClass().getClassLoader());}
        catch(ClassNotFoundException e){throw new IllegalStateException("Connector/J unavailable",e);}
    }
    public void contextDestroyed(ServletContextEvent event){
        ConnectionFactory.closeAll();
        var loader=getClass().getClassLoader();
        if(AbandonedConnectionCleanupThread.class.getClassLoader()==loader)
            AbandonedConnectionCleanupThread.checkedShutdown();
        DriverManager.drivers().filter(d->d.getClass().getClassLoader()==loader).forEach(d->{
            try{DriverManager.deregisterDriver(d);}
            catch(SQLException e){event.getServletContext().log("Could not unregister deployment JDBC driver");}
        });
    }
}
