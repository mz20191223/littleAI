package com.aiinquiry.patient.controller;

import com.aiinquiry.common.ApiResponse;
import com.aiinquiry.common.auth.AuthContext;
import com.aiinquiry.patient.dto.AccountRequest;
import com.aiinquiry.patient.dto.CaptchaCheckRequest;
import com.aiinquiry.patient.dto.CaptchaVO;
import com.aiinquiry.patient.dto.ForgotRequest;
import com.aiinquiry.patient.dto.LoginRequest;
import com.aiinquiry.patient.dto.MemberSaveRequest;
import com.aiinquiry.patient.dto.MemberVO;
import com.aiinquiry.patient.dto.UserVO;
import com.aiinquiry.patient.entity.AppUser;
import com.aiinquiry.patient.service.AuthService;
import com.aiinquiry.patient.service.CaptchaService;
import com.aiinquiry.patient.service.PatientService;
import com.aiinquiry.patient.service.ResetCodeService;
import com.aiinquiry.patient.service.WxService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "患者-账号与问诊人", description = "认「这份档案归谁」，以及本人/家庭成员的建档。账号只存 openid 或设备号，不收任何身份资料。")
@RestController
@RequestMapping("/api/patient")
@RequiredArgsConstructor
public class PatientController {

    private final PatientService service;

    private final AuthService authService;

    private final CaptchaService captchaService;

    private final WxService wxService;

    private final ResetCodeService resetCodeService;

    @Operation(summary = "认人", description = "小程序传 openId，H5 过渡期传 deviceId；都没有就新建一个账号。同一个设备后来有了 openid，会补进同一行而不是新建。")
    @PostMapping("/login")
    public ApiResponse<UserVO> login(@RequestBody LoginRequest req) {
        return ApiResponse.ok(toVO(service.login(req)));
    }

    @Operation(summary = "图形验证码的题面", description = "现画一张带干扰的 4 位字符图。字符答案不下发，只存在服务端内存里。")
    @GetMapping("/captcha")
    public ApiResponse<CaptchaVO> captcha() {
        return ApiResponse.ok(captchaService.create());
    }

    @Operation(summary = "比对验证码字符", description = "对上就把这张挂牌『已通过』，供登录时核验；对不上这张立即作废，得换一张重输。")
    @PostMapping("/captcha/check")
    public ApiResponse<Void> captchaCheck(@RequestBody CaptchaCheckRequest req) {
        captchaService.check(req.getId(), req.getCode());
        return ApiResponse.ok();
    }

    @Operation(summary = "登录（没有注册这一步）", description = "名字没被占就当场建号 —— 本机若有游客记录，是把那条原地升级，历史一并带过来。名字已被占用则校验密码。必须带一次通过了的图形验证码。")
    @PostMapping("/signin")
    public ApiResponse<UserVO> signIn(@RequestBody AccountRequest req) {
        // 先验人机，再谈密码：没有这一步，这个接口就是一个可以无限刷的撞库口子
        captchaService.consume(req.getCaptchaId());
        return ApiResponse.ok(authService.signIn(req.getUsername(), req.getPassword(), req.getDeviceId()));
    }

    @Operation(summary = "注册", description = "用户名 + 密码。本机如果已经有游客问诊记录，注册是把那条游客账号升级成正式账号，历史一并带过来，不搬数据。")
    @PostMapping("/register")
    public ApiResponse<UserVO> register(@RequestBody AccountRequest req) {
        return ApiResponse.ok(authService.register(req.getUsername(), req.getPassword(), req.getDeviceId()));
    }

    @Operation(summary = "用户名密码登录")
    @PostMapping("/password-login")
    public ApiResponse<UserVO> passwordLogin(@RequestBody AccountRequest req) {
        return ApiResponse.ok(authService.loginPassword(req.getUsername(), req.getPassword()));
    }

    @Operation(summary = "忘记密码·申请短码", description = "报用户名换一个 4 位短码；患者把短码发到公众号，公众号回 6 位验证码。")
    @PostMapping("/forgot/send")
    public ApiResponse<String> forgotSend(@RequestBody ForgotRequest req) {
        return ApiResponse.ok(resetCodeService.sendShort(req.getUsername()));
    }

    @Operation(summary = "忘记密码·改密", description = "公众号回的验证码 + 新密码，验证通过即改密并让旧令牌失效。")
    @PostMapping("/forgot/reset")
    public ApiResponse<Void> forgotReset(@RequestBody ForgotRequest req) {
        resetCodeService.reset(req.getUsername(), req.getCode(), req.getNewPassword());
        return ApiResponse.ok();
    }

    @Operation(summary = "退出登录", description = "清掉服务端令牌；前端同时要把本地 token 删掉，并换成新的游客身份。")
    @PostMapping("/logout")
    public ApiResponse<Void> logout(@RequestBody AccountRequest req) {
        authService.logout(req.getToken());
        return ApiResponse.ok();
    }

    private UserVO toVO(AppUser u) {
        UserVO vo = new UserVO();
        vo.setUserId(u.getId());
        vo.setUsername(u.getUsername());
        vo.setUsernameMasked(UserVO.mask(u.getUsername()));
        vo.setToken(u.getToken());
        vo.setNickname(u.getNickname());
        return vo;
    }

    @Operation(summary = "小程序登录", description = "前端 wx.login 拿到 code，后端换 openid 再认人。只认 openid，不取昵称头像。")
    @PostMapping("/wx-login")
    public ApiResponse<UserVO> wxLogin(@RequestBody LoginRequest req) {
        String openId = wxService.openId(req.getCode());
        LoginRequest r = new LoginRequest();
        r.setOpenId(openId);
        // 同一台设备之前匿名用过的档案，顺手并到这个 openid 上
        r.setDeviceId(req.getDeviceId());
        return ApiResponse.ok(toVO(service.login(r)));
    }

    @Operation(summary = "问诊人列表", description = "本人排第一，其余按建档先后。只返回启用中的。账号从令牌取。")
    @GetMapping("/members")
    public ApiResponse<List<MemberVO>> members() {
        return ApiResponse.ok(service.members(AuthContext.userId()));
    }

    @Operation(summary = "单个问诊人", description = "不是自己账号下的档案一律当不存在，不区分「没这个人」和「不是你的」。")
    @GetMapping("/members/{id}")
    public ApiResponse<MemberVO> member(@PathVariable Integer id) {
        return ApiResponse.ok(service.get(id, AuthContext.userId()));
    }

    @Operation(summary = "新建问诊人", description = "整份档案一起提交。关系选「本人」时，一个账号只允许有一条，多了会报错。")
    @PostMapping("/members")
    public ApiResponse<MemberVO> create(@RequestBody MemberSaveRequest req) {
        return ApiResponse.ok(service.save(req, null, AuthContext.userId()));
    }

    @Operation(summary = "修改问诊人", description = "整份覆盖；归属账号不跟着改，也不许改别人的。")
    @PutMapping("/members/{id}")
    public ApiResponse<MemberVO> update(@PathVariable Integer id, @RequestBody MemberSaveRequest req) {
        return ApiResponse.ok(service.save(req, id, AuthContext.userId()));
    }

    @Operation(summary = "删除问诊人", description = "只停用不物理删 —— 过去的问诊记录里存着姓名快照，删干净会变成无主的。")
    @DeleteMapping("/members/{id}")
    public ApiResponse<Void> remove(@PathVariable Integer id) {
        service.remove(id, AuthContext.userId());
        return ApiResponse.ok();
    }
}
