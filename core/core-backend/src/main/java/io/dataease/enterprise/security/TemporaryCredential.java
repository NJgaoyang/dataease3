package io.dataease.enterprise.security;

import io.dataease.enterprise.domain.UserSecurityEntity;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Objects;

public final class TemporaryCredential {
    private static final SecureRandom RANDOM=new SecureRandom();
    private static final long VALIDITY=24*60*60_000L;
    private static final long ROTATION_WINDOW=15*60_000L;
    private TemporaryCredential(){}

    public static String generate(){
        byte[] bytes=new byte[24];
        RANDOM.nextBytes(bytes);
        return "DE-A9-"+HexFormat.of().formatHex(bytes);
    }

    public static void issue(UserSecurityEntity state,long now){
        state.setMustChangePassword(true);
        state.setTemporaryExpiresAt(now+VALIDITY);
        state.setTemporarySession("");
    }

    private static boolean bootstrap(UserSecurityEntity state){
        return Objects.equals(state.getUserId(),EnterpriseConstants.BOOTSTRAP_ADMIN_USER_ID)
                &&state.getTemporaryExpiresAt()==0;
    }

    public static boolean mayLogin(UserSecurityEntity state,long now){
        return !state.isMustChangePassword()||bootstrap(state)
                ||state.getTemporaryExpiresAt()>now&&state.getTemporarySession().isEmpty();
    }

    /** Temporary credentials only authorize a short password-rotation session. */
    public static long rotationDeadline(UserSecurityEntity state,long now){
        if(!state.isMustChangePassword()||bootstrap(state))return Long.MAX_VALUE;
        if(!mayLogin(state,now))throw new IllegalStateException("Temporary credential is no longer valid");
        return Math.min(state.getTemporaryExpiresAt(),now+ROTATION_WINDOW);
    }

    public static void consume(UserSecurityEntity state,String session,long now){
        if(!state.isMustChangePassword()||bootstrap(state))return;
        if(!mayLogin(state,now)||session==null||session.isBlank())throw new IllegalStateException("Temporary credential is no longer valid");
        long deadline=rotationDeadline(state,now);
        state.setTemporarySession(session);
        state.setTemporaryExpiresAt(deadline);
    }

    public static boolean mayRotate(UserSecurityEntity state,String session,long now){
        return state.isMustChangePassword()&&(bootstrap(state)||state.getTemporaryExpiresAt()>now
                &&session!=null&&!session.isBlank()&&Objects.equals(state.getTemporarySession(),session));
    }

    public static void clear(UserSecurityEntity state){
        state.setTemporaryExpiresAt(0);
        state.setTemporarySession("");
    }
}
