package com.bb_docs.hermitix.orbit.store;

/**
 * {@code sys_upload} 的 insert 参数载体（可变）。
 *
 * <p>token 是主键（长随机串、非自增），无需 keyProperty 回填；仍用可变载体保持与
 * 其它 store 的 insert 形状一致（参数经 {@code #{}} 引用，MyBatis 按读写方法取值）。</p>
 */
public final class SysUploadInsert {

    private String token;
    private String storedKey;
    private String filename;
    private String contentType;
    private Long size;
    private String creator;
    private String createTime;

    public SysUploadInsert(String token, String storedKey, String filename, String contentType,
                           Long size, String creator, String createTime) {
        this.token = token;
        this.storedKey = storedKey;
        this.filename = filename;
        this.contentType = contentType;
        this.size = size;
        this.creator = creator;
        this.createTime = createTime;
    }

    public String token() { return token; }
    public void setToken(String token) { this.token = token; }
    public String storedKey() { return storedKey; }
    public void setStoredKey(String storedKey) { this.storedKey = storedKey; }
    public String filename() { return filename; }
    public void setFilename(String filename) { this.filename = filename; }
    public String contentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }
    public Long size() { return size; }
    public void setSize(Long size) { this.size = size; }
    public String creator() { return creator; }
    public void setCreator(String creator) { this.creator = creator; }
    public String createTime() { return createTime; }
    public void setCreateTime(String createTime) { this.createTime = createTime; }
}
