package io.dataease.permission.util;

import io.dataease.permission.model.LinkIdentity;
import io.dataease.permission.model.V3AdminProxy;
import io.dataease.permission.model.V3BaseUser;

/** Request identity bridge used by existing DataEase core code. */
public final class V3UserUtil {
    private static final ThreadLocal<Long> UID = new ThreadLocal<>();
    private static final ThreadLocal<V3BaseUser> USER = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> SYSTEM_ADMIN = new ThreadLocal<>();
    private static final ThreadLocal<V3AdminProxy> PROXY = ThreadLocal.withInitial(V3AdminProxy::new);
    private static final ThreadLocal<LinkIdentity> LINK = new ThreadLocal<>();

    private V3UserUtil() {}

    public static Long getUid() { return UID.get(); }
    public static void setUid(Long uid) { setOrRemove(UID, uid); }
    public static V3BaseUser getUser() { return USER.get(); }
    public static V3BaseUser getUser(Long uid) {
        V3BaseUser value = USER.get();
        return value != null && (uid == null || uid.equals(value.getId())) ? value : null;
    }
    public static void setUser(V3BaseUser user) { setOrRemove(USER, user); }
    public static boolean isSysAdmin() {
        return Boolean.TRUE.equals(SYSTEM_ADMIN.get()) && LINK.get() == null && !PROXY.get().isProxy();
    }
    public static boolean isSysAdmin(Long uid) { return uid != null && uid.equals(UID.get()) && isSysAdmin(); }
    public static void setSystemAdmin(boolean value) { if (value) SYSTEM_ADMIN.set(true); else SYSTEM_ADMIN.remove(); }
    public static V3AdminProxy getProxy() { return PROXY.get(); }
    public static void setProxy(Long oid) { PROXY.set(new V3AdminProxy(oid)); }
    public static void setProxy(V3AdminProxy proxy) { PROXY.set(proxy == null ? new V3AdminProxy() : proxy); }
    public static LinkIdentity getLink() { return LINK.get(); }
    public static void setLink(LinkIdentity link) { setOrRemove(LINK, link); }
    public static void clear() { UID.remove(); USER.remove(); SYSTEM_ADMIN.remove(); PROXY.remove(); LINK.remove(); }
    private static <T> void setOrRemove(ThreadLocal<T> holder, T value) { if (value == null) holder.remove(); else holder.set(value); }
}
