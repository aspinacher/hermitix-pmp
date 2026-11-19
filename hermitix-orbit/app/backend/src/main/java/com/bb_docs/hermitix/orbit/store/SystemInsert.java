package com.bb_docs.hermitix.orbit.store;

/** {@code sys_system} 的 insert 参数载体（可变）：自增 id 经 XML keyProperty 回填。 */
public final class SystemInsert {

    private Long id;
    private String name;
    private String code;
    private Object description;
    private Object ownerId;
    private String now;

    public SystemInsert(String name, String code, Object description, Object ownerId, String now) {
        this.name = name;
        this.code = code;
        this.description = description;
        this.ownerId = ownerId;
        this.now = now;
    }

    public Long id() { return id; }
    public void setId(Long id) { this.id = id; }
    public String name() { return name; }
    public String code() { return code; }
    public Object description() { return description; }
    public Object ownerId() { return ownerId; }
    public String now() { return now; }
}
