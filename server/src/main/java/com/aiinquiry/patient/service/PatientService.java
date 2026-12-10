package com.aiinquiry.patient.service;

import com.aiinquiry.common.BizException;
import com.aiinquiry.patient.dto.LoginRequest;
import com.aiinquiry.patient.dto.MemberSaveRequest;
import com.aiinquiry.patient.dto.MemberVO;
import com.aiinquiry.patient.entity.AppUser;
import com.aiinquiry.patient.entity.PatientMember;
import com.aiinquiry.patient.mapper.AppUserMapper;
import com.aiinquiry.patient.mapper.PatientMemberMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Period;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 账号与问诊人档案。
 *
 * 两条底线：
 * ① 账号只解决「这份档案归谁」，不存任何身份资料 —— 微信只给 openid，
 *    姓名性别生日都得患者自己填，填在 patient_member 里。
 * ② 「本人」一个账号只能有一条。患者第二次点「本人」时不该再建一份，
 *    否则同一个人两套既往史，问诊时按哪份算都说不清。
 */
@Service
@RequiredArgsConstructor
public class PatientService {

    /** 成员关系里代表本人的那一个，前后端只用这一个词 */
    public static final String SELF = "本人";

    private final AppUserMapper userMapper;
    private final PatientMemberMapper memberMapper;

    // ---------------------------------------------------------------- 账号

    /**
     * 认人：有 openId 按 openId 认，没有就按设备号认，都没有就建一条。
     *
     * 小程序接上后，同一个患者第一次进来是「设备号那行 + 空 openId」，
     * 这里会把 openId 补进那一行而不是新建 —— 否则他之前填的家人档案就串不到新账号上。
     */
    @Transactional
    public AppUser login(LoginRequest req) {
        String openId = trim(req.getOpenId());
        String deviceId = trim(req.getDeviceId());
        if (openId == null && deviceId == null) {
            throw BizException.badRequest("没有身份标识，无法建立账号");
        }

        AppUser user = null;
        if (openId != null) {
            user = userMapper.selectOne(new LambdaQueryWrapper<AppUser>().eq(AppUser::getOpenId, openId));
        }
        if (user == null && deviceId != null) {
            // 只认游客行（username 为空）：这台设备注册过账号之后，同一个 deviceId 上还会
            // 再产生新的游客行，取最新那条；注册账号不参与游客认领，否则退出登录会被自动登回去
            user = userMapper.selectOne(new LambdaQueryWrapper<AppUser>()
                    .eq(AppUser::getDeviceId, deviceId)
                    .isNull(AppUser::getUsername)
                    .orderByDesc(AppUser::getId)
                    .last("limit 1"));
            // 这台设备之前是匿名用的，现在有 openid 了：补进同一行，档案不搬家
            if (user != null && openId != null) {
                user.setOpenId(openId);
            }
        }

        LocalDateTime now = LocalDateTime.now();
        if (user == null) {
            user = new AppUser();
            user.setOpenId(openId);
            user.setDeviceId(deviceId);
            user.setNickname(trim(req.getNickname()));
            user.setCreatedAt(now);
            user.setLastActiveAt(now);
            user.setToken(AuthService.newToken());
            userMapper.insert(user);
            return user;
        }

        user.setLastActiveAt(now);
        user.setToken(AuthService.newToken());
        if (StringUtils.hasText(req.getNickname())) {
            user.setNickname(trim(req.getNickname()));
        }
        userMapper.updateById(user);
        return user;
    }

    // ---------------------------------------------------------------- 档案

    /** 某账号下的全部问诊人，本人排第一，其余按建档先后 */
    public List<MemberVO> members(Integer userId) {
        if (userId == null) {
            throw BizException.badRequest("缺少账号");
        }
        List<PatientMember> rows = memberMapper.selectList(new LambdaQueryWrapper<PatientMember>()
                .eq(PatientMember::getUserId, userId)
                .eq(PatientMember::getStatus, 1)
                .orderByDesc(PatientMember::getIsSelf)
                .orderByAsc(PatientMember::getId));
        List<MemberVO> list = new ArrayList<>();
        for (PatientMember m : rows) {
            list.add(toVO(m));
        }
        return list;
    }

    /**
     * 取一份档案。
     *
     * 账号对不上时一律说「已经删掉了」，不说「不是你的」——
     * 后者等于告诉对方「这个编号存在，只是不归你」，把编号是不是有效这件事漏了出去。
     * 患者自己看到的原因也没什么区别：反正都是拿不到。
     */
    public MemberVO get(Integer id, Integer userId) {
        return toVO(owned(id, userId));
    }

    /** 取出来顺手校验归属；这个文件的增改删都走它，免得某一处忘了校验 */
    private PatientMember owned(Integer id, Integer userId) {
        PatientMember m = memberMapper.selectById(id);
        if (m == null || !Integer.valueOf(1).equals(m.getStatus()) || !Objects.equals(m.getUserId(), userId)) {
            throw BizException.badRequest("这位问诊人已经删掉了");
        }
        return m;
    }

    @Transactional
    public MemberVO save(MemberSaveRequest req, Integer id, Integer userId) {
        String relation = trim(req.getRelation());
        String name = trim(req.getName());
        if (userId == null) {
            throw BizException.unauthorized("登录已失效，请重新登录");
        }
        if (relation == null) {
            throw BizException.badRequest("请选择成员关系");
        }
        if (name == null) {
            throw BizException.badRequest("请填姓名");
        }
        if (req.getBirthday() != null && req.getBirthday().isAfter(LocalDate.now())) {
            throw BizException.badRequest("出生日期不能晚于今天");
        }
        if (req.getGender() != null && req.getGender() != 1 && req.getGender() != 2) {
            throw BizException.badRequest("性别只能选男或女");
        }

        boolean isSelf = SELF.equals(relation);
        PatientMember m;
        if (id == null) {
            m = new PatientMember();
            // 归属只认令牌，不认请求体里的 userId —— 那是可以随手改的
            m.setUserId(userId);
            m.setStatus(1);
        } else {
            m = owned(id, userId);
        }

        // 本人只能有一条：改的是本人就查「除了我之外还有没有本人」
        if (isSelf) {
            Long others = memberMapper.selectCount(new LambdaQueryWrapper<PatientMember>()
                    .eq(PatientMember::getUserId, m.getUserId())
                    .eq(PatientMember::getIsSelf, 1)
                    .eq(PatientMember::getStatus, 1)
                    .ne(id != null, PatientMember::getId, id));
            if (others != null && others > 0) {
                throw BizException.badRequest("已经有一份本人档案了，改那一份就行");
            }
        }

        m.setRelation(relation);
        m.setName(name);
        m.setGender(req.getGender());
        m.setBirthday(req.getBirthday());
        m.setHeightCm(req.getHeightCm());
        m.setAllergy(trim(req.getAllergy()));
        m.setDiseaseHistory(trim(req.getDiseaseHistory()));
        m.setSurgeryHistory(trim(req.getSurgeryHistory()));
        m.setMedicationHistory(trim(req.getMedicationHistory()));
        m.setDrinking(trim(req.getDrinking()));
        m.setSmoking(trim(req.getSmoking()));
        m.setFamilyHistory(trim(req.getFamilyHistory()));
        m.setIsSelf(isSelf ? 1 : 0);

        if (id == null) {
            memberMapper.insert(m);
        } else {
            memberMapper.updateById(m);
        }
        return toVO(m);
    }

    /**
     * 删除问诊人：只停用不物理删。
     * 他过去的问诊记录里存着姓名和关系快照，删干净了那些记录就成了无主的。
     */
    @Transactional
    public void remove(Integer id, Integer userId) {
        PatientMember m = memberMapper.selectById(id);
        if (m == null || !Objects.equals(m.getUserId(), userId)) {
            // 删不到就当删过了：既不报错也不透露这条编号存不存在
            return;
        }
        m.setStatus(0);
        memberMapper.updateById(m);
    }

    // ---------------------------------------------------------------- 出参组装

    private MemberVO toVO(PatientMember m) {
        MemberVO vo = new MemberVO();
        vo.setId(m.getId());
        vo.setRelation(m.getRelation());
        vo.setName(m.getName());
        vo.setGender(m.getGender());
        vo.setGenderText(genderText(m.getGender()));
        vo.setBirthday(m.getBirthday());
        vo.setAge(age(m.getBirthday()));
        vo.setHeightCm(m.getHeightCm());
        vo.setAllergy(m.getAllergy());
        vo.setDiseaseHistory(m.getDiseaseHistory());
        vo.setSurgeryHistory(m.getSurgeryHistory());
        vo.setMedicationHistory(m.getMedicationHistory());
        vo.setDrinking(m.getDrinking());
        vo.setSmoking(m.getSmoking());
        vo.setFamilyHistory(m.getFamilyHistory());
        vo.setSelf(Integer.valueOf(1).equals(m.getIsSelf()));
        // 三项齐了才算能用来问诊：姓名谁都要，性别和年龄是辨证的第一道分岔
        vo.setComplete(m.getName() != null && m.getGender() != null && m.getBirthday() != null);
        return vo;
    }

    private String genderText(Integer gender) {
        if (Objects.equals(gender, 1)) {
            return "男";
        }
        if (Objects.equals(gender, 2)) {
            return "女";
        }
        return "";
    }

    private Integer age(LocalDate birthday) {
        if (birthday == null) {
            return null;
        }
        return Period.between(birthday, LocalDate.now()).getYears();
    }

    private String trim(String v) {
        if (v == null) {
            return null;
        }
        String t = v.trim();
        return t.isEmpty() ? null : t;
    }
}
