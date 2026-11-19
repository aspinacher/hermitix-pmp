package com.bb_docs.hermitix.orbit.store;

/**
 * {@code sys_layout_scheme} 的 insert 参数载体（可变）。
 *
 * <p>为什么不让 record 直接当 insert 参数：自增回填要由 Jdbc3KeyGenerator 往参数对象
 * **写** {@code keyProperty} 指向的属性，而 record 组件没有 setter（hermitix-seed
 * 2026-11-18 探针实测：{@code MetaObject.setValue("id", ...)} 对 record 抛
 * {@code ReflectionException}）。故 XML {@code useGeneratedKeys="true" keyProperty="id"}，
 * insert 执行后 id 回填进来。</p>
 */
public final class LayoutSchemeInsert {

    private String code;
    private String name;
    private String client;
    private String scope;
    private String owner;
    private String payload;
    private Integer isDefault;
    private Integer builtin;
    private String createTime;
    private String updateTime;

    /** insert 执行后由 MyBatis 回填的自增主键（XML keyProperty="id"）。 */
    private Long id;

    public LayoutSchemeInsert(String code, String name, String client, String scope, String owner,
                              String payload, Integer isDefault, Integer builtin,
                              String createTime, String updateTime) {
        this.code = code;
        this.name = name;
        this.client = client;
        this.scope = scope;
        this.owner = owner;
        this.payload = payload;
        this.isDefault = isDefault;
        this.builtin = builtin;
        this.createTime = createTime;
        this.updateTime = updateTime;
    }

    public String code() { return code; }
    public void setCode(String code) { this.code = code; }
    public String name() { return name; }
    public void setName(String name) { this.name = name; }
    public String client() { return client; }
    public void setClient(String client) { this.client = client; }
    public String scope() { return scope; }
    public void setScope(String scope) { this.scope = scope; }
    public String owner() { return owner; }
    public void setOwner(String owner) { this.owner = owner; }
    public String payload() { return payload; }
    public void setPayload(String payload) { this.payload = payload; }
    public Integer isDefault() { return isDefault; }
    public void setIsDefault(Integer isDefault) { this.isDefault = isDefault; }
    public Integer builtin() { return builtin; }
    public void setBuiltin(Integer builtin) { this.builtin = builtin; }
    public String createTime() { return createTime; }
    public void setCreateTime(String createTime) { this.createTime = createTime; }
    public String updateTime() { return updateTime; }
    public void setUpdateTime(String updateTime) { this.updateTime = updateTime; }
    public Long id() { return id; }
    public void setId(Long id) { this.id = id; }
}
