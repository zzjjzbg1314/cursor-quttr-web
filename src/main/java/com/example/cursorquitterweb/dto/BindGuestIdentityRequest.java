package com.example.cursorquitterweb.dto;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;

/**
 * 临时付费账号安全补绑 Google / Apple 第三方身份请求 DTO。
 */
public class BindGuestIdentityRequest {

    @NotBlank(message = "身份类型不能为空")
    @Size(max = 20, message = "身份类型长度不能超过20个字符")
    private String identityType;

    @NotBlank(message = "身份ID不能为空")
    @Size(max = 128, message = "身份ID长度不能超过128个字符")
    private String identityId;

    @NotBlank(message = "身份令牌不能为空")
    private String idToken;

    @Size(max = 255, message = "邮箱长度不能超过255个字符")
    private String email;

    @Size(max = 128, message = "显示名称长度不能超过128个字符")
    private String displayName;

    @Size(max = 512, message = "头像URL长度不能超过512个字符")
    private String photoUrl;

    public String getIdentityType() {
        return identityType;
    }

    public void setIdentityType(String identityType) {
        this.identityType = identityType;
    }

    public String getIdentityId() {
        return identityId;
    }

    public void setIdentityId(String identityId) {
        this.identityId = identityId;
    }

    public String getIdToken() {
        return idToken;
    }

    public void setIdToken(String idToken) {
        this.idToken = idToken;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getPhotoUrl() {
        return photoUrl;
    }

    public void setPhotoUrl(String photoUrl) {
        this.photoUrl = photoUrl;
    }
}
