"""登录即注册 + 滑块验证的冒烟脚本。

不用浏览器，直接打接口。滑块答案从图形里反解（缺口被压暗、方块图与它内容一致），
这样能覆盖「拖对了才能登录」这条链路，而不只是测接口通不通。
"""
import base64
import io
import json
import urllib.request

import numpy as np
from PIL import Image

BASE = 'http://127.0.0.1:8080/api'


def post(path, body):
    req = urllib.request.Request(
        BASE + path,
        data=json.dumps(body).encode(),
        headers={'Content-Type': 'application/json'},
    )
    try:
        with urllib.request.urlopen(req) as r:
            return json.loads(r.read())
    except urllib.error.HTTPError as e:
        return json.loads(e.read())


def get(path):
    with urllib.request.urlopen(BASE + path) as r:
        return json.loads(r.read())


def solve(vo):
    bg = np.array(Image.open(io.BytesIO(base64.b64decode(vo['bg'].split(',')[1]))).convert('RGB'), dtype=float)
    tile = np.array(Image.open(io.BytesIO(base64.b64decode(vo['tile'].split(',')[1]))).convert('RGB'), dtype=float)
    t = tile[3:-3, 3:-3]
    gy, size = vo['y'], vo['tileSize']
    best = (-9, 0)
    for x in range(0, bg.shape[1] - size + 1):
        r = bg[gy + 3:gy + size - 3, x + 3:x + size - 3]
        c = np.corrcoef(t.ravel(), r.ravel())[0, 1]
        if c > best[0]:
            best = (c, x)
    return best[1]


def fresh_captcha():
    """拉一张、解出缺口、并把这次拖动「拖对」—— 返回可以拿去登录的题号。"""
    vo = get('/patient/captcha')['data']
    x = solve(vo)
    r = post('/patient/captcha/check', {'id': vo['id'], 'x': x})
    assert r['code'] == 0, r
    return vo['id'], x


def main():
    ok = []

    # 1. 新名字 = 建号
    cid, x = fresh_captcha()
    r = post('/patient/signin', {'username': 'smoke_a1', 'password': 'abc123', 'deviceId': 'd_smoke_a', 'captchaId': cid})
    ok.append(('建号 created=true', r['code'] == 0 and r['data']['created'] is True, r))
    uid_a = r['data']['userId'] if r['code'] == 0 else None

    # 2. 同名同密码 = 登录，不再建号
    cid, x = fresh_captcha()
    r = post('/patient/signin', {'username': 'smoke_a1', 'password': 'abc123', 'captchaId': cid})
    ok.append(('同名登录 created=false', r['code'] == 0 and r['data']['created'] is False and r['data']['userId'] == uid_a, r))

    # 3. 同名错密码 = 拒
    cid, x = fresh_captcha()
    r = post('/patient/signin', {'username': 'smoke_a1', 'password': 'wrong123', 'captchaId': cid})
    ok.append(('错密码被拒', r['code'] != 0, r))

    # 4. 游客原地升级：userId 不变
    r = post('/patient/login', {'deviceId': 'd_smoke_b'})
    guest_uid = r['data']['userId']
    cid, x = fresh_captcha()
    r = post('/patient/signin', {'username': 'smoke_b1', 'password': 'abc123', 'deviceId': 'd_smoke_b', 'captchaId': cid})
    ok.append(('游客就地升级 userId 不变', r['code'] == 0 and r['data']['userId'] == guest_uid, r))

    # 5. 拖错 = 拒，且这张作废
    cid, x = fresh_captcha()
    bad = 200 if x < 30 else 20
    r = post('/patient/captcha/check', {'id': cid, 'x': bad})
    r2 = post('/patient/captcha/check', {'id': cid, 'x': x})
    ok.append(('拖错作废（改对也不行）', r['code'] != 0 and r2['code'] != 0, [r, r2]))

    # 6. 过期/伪造 id
    r = post('/patient/signin', {'username': 'smoke_c1', 'password': 'abc123', 'captchaId': 'nope'})
    ok.append(('伪造验证码被拒', r['code'] != 0, r))

    for name, good, payload in ok:
        print(('PASS  ' if good else 'FAIL  ') + name)
        if not good:
            print('      ', json.dumps(payload, ensure_ascii=False)[:200])


main()
