package io.dataease.permission.model;

/** Minimal authenticated-user projection exposed to core modules. */
public final class V3BaseUser {
    private Long id;
    private Long oid;
    private String account;
    private String name;
    private Boolean enable;

    public V3BaseUser() { }
    public V3BaseUser(Long id, Long oid, String account, String name, Boolean enable) {
        this.id = id; this.oid = oid; this.account = account; this.name = name; this.enable = enable;
    }
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getOid() { return oid; }
    public void setOid(Long oid) { this.oid = oid; }
    public String getAccount() { return account; }
    public void setAccount(String account) { this.account = account; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public Boolean getEnable() { return enable; }
    public void setEnable(Boolean enable) { this.enable = enable; }
}
