package io.dataease.plugins.vo;

/**
 * Public metadata contract shared by the core runtime and extension plug-ins.
 *
 * <p>Only fields consumed by the community runtime are modeled here. Unknown
 * fields in extension descriptors are ignored by the shared JsonUtil mapper.</p>
 */
public class DataEasePluginVO {

    private String moduleName;
    private String name;
    private String description;
    private String version;
    private String author;
    private String config;
    private String icon;

    public String getModuleName() {
        return moduleName;
    }

    public void setModuleName(String moduleName) {
        this.moduleName = moduleName;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getVersion() {
        return version;
    }

    public void setVersion(String version) {
        this.version = version;
    }

    public String getAuthor() {
        return author;
    }

    public void setAuthor(String author) {
        this.author = author;
    }

    public String getConfig() {
        return config;
    }

    public void setConfig(String config) {
        this.config = config;
    }

    public String getIcon() {
        return icon;
    }

    public void setIcon(String icon) {
        this.icon = icon;
    }
}
