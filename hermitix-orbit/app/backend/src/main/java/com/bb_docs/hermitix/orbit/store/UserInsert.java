package com.bb_docs.hermitix.orbit.store;

/** {@code sys_user} 的 insert 参数载体（可变）：自增 id 经 XML keyProperty 回填（record 无 setter）。 */
public final class UserInsert {

    private Long id;
    private String username;
    private String password;
    private String nickname;
    private String email;
    private String now;

    public UserInsert(String username, String password, String nickname, String email, String now) {
        this.username = username;
        this.password = password;
        this.nickname = nickname;
        this.email = email;
        this.now = now;
    }

    public Long id() { return id; }
    public void setId(Long id) { this.id = id; }
    public String username() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String password() { return password; }
    public void setPassword(String password) { this.password = password; }
    public String nickname() { return nickname; }
    public void setNickname(String nickname) { this.nickname = nickname; }
    public String email() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String now() { return now; }
    public void setNow(String now) { this.now = now; }
}
