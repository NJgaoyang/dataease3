package io.dataease.permission.model;

/** Trusted administrator proxy scope. */
public record V3AdminProxy(Long proxyOid) {
    public V3AdminProxy() { this(null); }
    public boolean isProxy() { return proxyOid != null; }
    public Long getProxyOid() { return proxyOid; }
}
