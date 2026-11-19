package com.bb_docs.hermitix.orbit.store;

/** {@code sys_project} 的 insert 参数载体（可变）：自增 id 经 XML keyProperty 回填。 */
public final class ProjectInsert {

    private Long id;
    private long systemId;
    private String name;
    private String slug;
    private Object description;
    private String visibility;
    private Object ownerId;
    private String now;

    public ProjectInsert(long systemId, String name, String slug, Object description,
                         String visibility, Object ownerId, String now) {
        this.systemId = systemId;
        this.name = name;
        this.slug = slug;
        this.description = description;
        this.visibility = visibility;
        this.ownerId = ownerId;
        this.now = now;
    }

    public Long id() { return id; }
    public void setId(Long id) { this.id = id; }
    public long systemId() { return systemId; }
    public String name() { return name; }
    public String slug() { return slug; }
    public Object description() { return description; }
    public String visibility() { return visibility; }
    public Object ownerId() { return ownerId; }
    public String now() { return now; }
}
