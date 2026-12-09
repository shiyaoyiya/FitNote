package com.fitnote.modules.user.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 绑定 / 更换邮箱。邮箱须符合格式，且不能与其他账号重复。
 */
@Data
public class BindEmailDTO {
    @NotBlank(message = "邮箱必填")
    @Email(message = "邮箱格式不正确")
    private String email;
}
