package com.daniel.health.morrow.remote;

import android.os.Handler;
import android.os.Looper;
import com.google.gson.JsonObject;
import java.lang.reflect.Field;
import okhttp3.HttpUrl;

/** Disposable seeded account for mission tests; no preferences or real server/session access. */
public final class MissionCollectionMemoryGateway {
    public final HealthGateway gateway;
    private final MemoryStore store=new MemoryStore();
    private HealthGateway previous;
    private Field instanceField;
    private boolean installed;
    public MissionCollectionMemoryGateway(String baseUrl){
        if(!"127.0.0.1".equals(HttpUrl.get(baseUrl).host()))throw new IllegalArgumentException("Loopback fixture required");
        JsonObject member=new JsonObject();member.addProperty("id",17);member.addProperty("profileCompleted",true);
        long now=System.currentTimeMillis();store.replace(new SessionSnapshot("mission-memory-only",17,"synthetic-mission-access","synthetic-mission-refresh",now+3600000,now+7200000,member));
        Handler main=new Handler(Looper.getMainLooper());gateway=new HealthGateway(baseUrl,true,store,main::post);
    }
    /** Call on the main thread; restore before discarding this fixture. */
    public void install(){
        if(installed)return;
        try{instanceField=HealthGateway.class.getDeclaredField("instance");instanceField.setAccessible(true);previous=(HealthGateway)instanceField.get(null);instanceField.set(null,gateway);installed=true;}
        catch(ReflectiveOperationException failure){throw new AssertionError(failure);}
    }
    public void discard(){
        try{if(installed){instanceField.set(null,previous);installed=false;}}
        catch(IllegalAccessException failure){throw new AssertionError(failure);}
        finally{store.clear();}
    }
    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot current;
        public synchronized SessionSnapshot current(){return current;}
        public synchronized void replace(SessionSnapshot next){current=next;}
        public synchronized boolean replaceIfCurrent(SessionSnapshot expected,SessionSnapshot next){if(current==null || !current.sameTokens(expected))return false;current=next;return true;}
        public synchronized boolean clearIfCurrent(SessionSnapshot expected){if(current==null || !current.sameSession(expected))return false;current=null;return true;}
        public synchronized SessionSnapshot clear(){SessionSnapshot old=current;current=null;return old;}
    }
}
