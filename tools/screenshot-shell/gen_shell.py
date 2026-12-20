#!/usr/bin/env python3
"""生成截图「带壳」用的壳素材（shell.png / shell.json / shell.svg）。

对象：小米平板 7（Xiaomi Pad 7，代号 uke）。全部数值来自官方参数与系统实测：

  机身      长度 251.22 mm，宽度 173.42 mm，厚度 6.18 mm（官网参数页）
  屏幕      11.2 英寸 3:2，3200 × 2136 px
  屏幕圆角  48 px（系统 WindowManager 的 RoundedCorners：radius=48，
            center=Point(48,48)…Point(3152,48)）
  机身圆角  内圆角 + 边框（同心，四边与四角黑边等宽）→ 150 px

推导：
  px/mm = hypot(3200, 2136) / (11.2 × 25.4) = 13.5243
  横屏 content 3200 × 2136
    左右边框 = (251.22 − 3200/13.5243) / 2 × 13.5243 = 98.8 → 99 px
    上下边框 = (173.42 − 2136/13.5243) / 2 × 13.5243 = 104.7 → 105 px
  竖屏 content 2136 × 3200（左右 / 上下互换）

摄像头（前摄）画在横屏的上边框正中：深色玻璃 + 外圈亮环 + 斜向高光；
音量键 / 电源键画在横屏上边框靠左（金属渐变凸条，参照小米官方手机壳素材的画法）。
竖屏不画前摄与按键：旋转方向不确定，画哪条边都可能是错的。

输出目录结构（多设备；目录名 = 设备代号 Build.DEVICE）：
  out/uke/land/{shell.png, shell.json, shell.svg}
  out/uke/port/{shell.png, shell.json, shell.svg}

shell.json 字段名与 ShellInfoBean 一致（宽度字段就叫 "with"，是 AOSP 那边的拼写）。
"""

import json
import math
import os
import sys

from PIL import Image, ImageDraw

DEVICE = "uke"

# ---- 设备参数（小米平板 7 / uke，官网参数页） ----
BODY_LEN_MM = 251.22   # 长度（横屏的左右方向）
BODY_WID_MM = 173.42   # 宽度（横屏的上下方向）
SCREEN_INCH = 11.2
CONTENT = {
    "land": (3200, 2136),
    "port": (2136, 3200),
}

# 每毫米像素数（用屏幕对角线标定）
_PPM = math.hypot(*CONTENT["land"]) / (SCREEN_INCH * 25.4)

# 边框宽度（px）：以官方横屏产品图实测为准（设备 437x300px ↔ 251.22x173.42mm）：
#   左右边框 11px → 11/437×3398 = 86 px（≈6.3mm）
#   上下边框 12px → 12/300×2346 = 94 px（≈6.9mm）
# 物理差算出来的是 99/105，比官方图宽 —— 官方图里屏幕显示区更贴近边缘，
# 以官方图（用户看到的实机观感）为准。
MARGIN_LAND_H = 86   # 左右
MARGIN_LAND_V = 94   # 上下

# 圆角：内 = 系统 RoundedCorners 实测；
# 外 = 从官方产品图量出来的比值换算：官方图（横屏 437x300）圆角 ~16px
#      → 16/437 × 3398 ≈ 124 px（同心圆角：内 = 外 − 边框宽度）
RADIUS_INNER = 48
RADIUS_OUTER = 124

PANEL_TOP = (16, 17, 19)
PANEL_BOTTOM = (11, 12, 13)

# 官方图实测：黑版正面=整片纯黑玻璃 (13,14,14)，没有宽的金属环带；
# 只有最外缘一圈极细的轮廓线，以及侧边按键露出来的一点亮条。
RIM_W = 0
EDGE_W = 2                      # 外缘轮廓线宽（px）
# 中框 / 按键渐变见下方 PALETTES（按 --color 选择）

# 后盖配色：小米平板 7 三种官方颜色（黑色 / 青杉绿 / 天际蓝）。
# 金属中框的颜色随配色变；面板都是黑玻璃。数值取自官方产品图的观感估色，
# 生成时用 --color 选择；默认 black。
PALETTES = {
    "black": {
        # 官方图（黑版）实测：正面整片 (13,14,14)；电源键亮灰 (185,188,193)、
        # 音量键深灰 (69,75,73)；外缘没有亮金属环。
        "metal": [
            (0.00, (16, 17, 19)),
            (0.50, (13, 14, 14)),
            (1.00, (11, 12, 13)),
        ],
        "key": [
            (0.00, (188, 191, 196)),
            (0.30, (150, 153, 158)),
            (1.00, (96, 98, 102)),
        ],
        "metal_dark": [
            (0.00, (82, 87, 86)),
            (0.30, (69, 75, 73)),
            (1.00, (46, 50, 49)),
        ],
        "rim_line": (40, 42, 44),
        # 外缘一圈后盖金属色（官方图实测：1~2px 的 (101,102,107)，抗锯齿外晕 ~(157,156,160)）
        "edge_line": (101, 102, 107),
        "edge_halo": (150, 151, 156),
        "cam_ring": (70, 72, 76),
    },
    "green": {
        "metal": [
            (0.00, (18, 20, 18)),
            (0.50, (13, 14, 14)),
            (1.00, (11, 12, 12)),
        ],
        "metal_dark": [
            (0.00, (88, 110, 86)),
            (0.30, (70, 92, 70)),
            (1.00, (46, 62, 48)),
        ],
        "key": [
            (0.00, (196, 214, 192)),
            (0.35, (138, 156, 134)),
            (1.00, (70, 86, 68)),
        ],
        "rim_line": (100, 116, 98),
        "edge_line": (102, 116, 100),
        "edge_halo": (150, 165, 148),
        "cam_ring": (94, 104, 96),
    },
    "blue": {
        "metal": [
            (0.00, (18, 19, 22)),
            (0.50, (13, 14, 14)),
            (1.00, (11, 12, 13)),
        ],
        "metal_dark": [
            (0.00, (92, 118, 146)),
            (0.30, (70, 96, 124)),
            (1.00, (42, 62, 86)),
        ],
        "key": [
            (0.00, (200, 222, 244)),
            (0.35, (140, 168, 198)),
            (1.00, (66, 92, 124)),
        ],
        "rim_line": (98, 124, 154),
        "edge_line": (102, 118, 140),
        "edge_halo": (150, 165, 185),
        "cam_ring": (92, 104, 120),
    },
}

COLOR_KEYS = {
    "BK": "black",   # 黑色
    "LG": "green",   # 青杉绿
    "PU": "blue",    # 天际蓝
}
COLOR = os.environ.get("SHELL_COLOR", "BK")
COLOR_NAME = COLOR_KEYS[COLOR]

CAMERA_R = 21          # 前摄孔半径（px，≈3.1mm 直径）
CAMERA_RING = (98, 98, 102)

# 按键（横屏，位置按用户真机确认）：
#   电源键 —— 左边（短边）靠上
#   音量键 —— 上边（长边）靠左
# 按键是侧面的凸起，正面视角下只在机身**外侧**露一条边（官方图里伸出机身 1~3px）。
# 所以画布要在左边/上边各外扩 KEY_PROTRUDE，按键画在外扩出来的那条里，
# 不能压到后盖金属色外缘线上。
KEY_PROTRUDE = 10   # 按键伸出机身的量（px）
# 长度占比（官方图实测：电源 15/300 设备高、音量 67/300）
# 位置按用户手绘标注（截图 1756×1387 上量得）：
#   音量键（上边靠左）：x 10.6% → 18.7%，占宽 8.1%
#   电源键（左边靠上）：y 8.4% → 15.7%，占高 7.3%
# 按用户手绘标注量：电量键 y 250..420（图 2334 高，含 10px pad）；
# 音量键 x 360..625（图 3382 宽，含 10px pad）
# 按用户手绘标注（u1644，3382×2334）重新量：
#   电源键（左边）：y 笔画中心线 248..419 → 248..420，长 172
#   音量键（上边）：x 笔画 358..619，用户要求右边再收一点 → 354..612，长 258
KEY_PWR_LEN_FRAC = 172 / 2324   # 0.0740
KEY_VOL_LEN_FRAC = 258 / 3372   # 0.0765
KEY_PWR_Y_FRAC = (272 - 10) / 2324   # 0.1127（用户两次要求再低一点）
KEY_VOL_X_FRAC = (354 - 10) / 3372   # 0.1020

SUPERSAMPLE = 3

_PAL = PALETTES[COLOR_NAME]
METAL_STOPS = _PAL["metal"]
KEY_STOPS = _PAL["key"]
KEY_DARK_STOPS = _PAL["metal_dark"]
RIM_LINE = _PAL["rim_line"]
EDGE_LINE = _PAL["edge_line"]
EDGE_HALO = _PAL["edge_halo"]
# 官方图 1~2px → 我们 3372 宽要 ×7.7 → 约 12px；7 嫌粗、4 嫌细 → 6px
EDGE_W = 6
CAMERA_RING = _PAL["cam_ring"]


def vgrad(w, h, stops):
    """竖向多段渐变图。stops = [(pos0..1, (r,g,b)), ...]（按 pos 升序）。"""
    grad = Image.new("RGBA", (1, h))
    gd = ImageDraw.Draw(grad)
    for y in range(h):
        t = y / max(1, h - 1)
        c = stops[-1][1]
        for i in range(len(stops) - 1):
            p0, c0 = stops[i]
            p1, c1 = stops[i + 1]
            if p0 <= t <= p1:
                f = 0 if p1 == p0 else (t - p0) / (p1 - p0)
                c = tuple(int(c0[j] + (c1[j] - c0[j]) * f) for j in range(3))
                break
        gd.point((0, y), fill=c + (255,))
    return grad.resize((w, h))


def _smoothstep(a, b, x):
    if a == b:
        return 1.0 if x >= b else 0.0
    t = (x - a) / (b - a)
    t = 0.0 if t < 0 else (1.0 if t > 1 else t)
    return t * t * (3 - 2 * t)


def _stops(stops, t):
    """分段平滑查表：stops = [(pos, v), ...]（pos 升序）。"""
    if t <= stops[0][0]:
        return stops[0][1]
    for i in range(len(stops) - 1):
        p0, v0 = stops[i]
        p1, v1 = stops[i + 1]
        if t <= p1:
            f = (t - p0) / (p1 - p0) if p1 > p0 else 1.0
            f = f * f * (3 - 2 * f)
            return v0 + (v1 - v0) * f
    return stops[-1][1]


def draw_metal_key(img, x0, y0, x1, y1, radius, vertical):
    """侧边金属按键（逐像素解析抗锯齿）。

    用圆角矩形 SDF 算覆盖度，再沿「厚度」方向做金属明暗：
    外沿微暗 → 弧面窄高光 → 中段金属 → 贴机身一侧的过渡阴影；
    两端圆头收光，沿长度带极轻微的反光起伏，最外 1px 描边压暗勾轮廓。

    亮度标尺与 App 里的 recolorPng 对齐：<30 不上色、>210 不上色，
    按键面取 40~120 → 上色后是「所选颜色 × 明暗」。
    """
    px = img.load()
    W, H = img.size
    w = float(x1 - x0)
    h = float(y1 - y0)
    cx = (x0 + x1) / 2.0
    cy = (y0 + y1) / 2.0
    hw = w / 2.0
    hh = h / 2.0
    r = min(float(radius), hw, hh)
    prof = [(0.00, 40.0), (0.05, 70.0), (0.13, 110.0), (0.24, 118.0),
            (0.42, 100.0), (0.64, 80.0), (0.84, 60.0), (1.00, 38.0)]
    for Y in range(int(y0) - 1, int(y1) + 1):
        if Y < 0 or Y >= H:
            continue
        for X in range(int(x0) - 1, int(x1) + 1):
            if X < 0 or X >= W:
                continue
            fx = X + 0.5
            fy = Y + 0.5
            qx = abs(fx - cx) - (hw - r)
            qy = abs(fy - cy) - (hh - r)
            d = math.hypot(max(qx, 0.0), max(qy, 0.0)) + min(max(qx, qy), 0.0) - r
            cov = 0.5 - d
            if cov <= 0:
                continue
            if cov > 1.0:
                cov = 1.0
            if vertical:
                t = (fx - x0) / w
                along = (fy - y0) / h
            else:
                t = (fy - y0) / h
                along = (fx - x0) / w
            t = 0.0 if t < 0 else (1.0 if t > 1 else t)
            lum = _stops(prof, t)
            # 圆头两端收光
            k = min(along, 1.0 - along)
            lum *= 0.80 + 0.20 * _smoothstep(0.0, 0.09, k)
            # 沿长度轻微反光起伏
            lum *= 1.0 + 0.035 * math.sin(along * 6.2832 + 0.6)
            # 1px 描边压暗
            rim = _smoothstep(0.0, 1.3, -d)
            lum *= 0.50 + 0.50 * rim
            v = int(max(0.0, min(235.0, round(lum))))
            dst = px[X, Y]
            da = dst[3] / 255.0
            sa = cov
            oa = sa + da * (1.0 - sa)
            if oa <= 0:
                continue
            nr = (v * sa + dst[0] * da * (1.0 - sa)) / oa
            ng = (v * sa + dst[1] * da * (1.0 - sa)) / oa
            nb = (v * sa + dst[2] * da * (1.0 - sa)) / oa
            px[X, Y] = (int(round(nr)), int(round(ng)), int(round(nb)),
                        int(round(oa * 255)))


def draw_camera(img, cx, cy, r):
    """前摄：逐像素解析径向剖面（天然抗锯齿）。

    结构（由外到内）：
      0.865~1.00  护圈（深色，比面板略亮；不画亮描边）
      0.80 ~0.865 阴影缝（护圈和玻璃之间的一圈深槽）
      0.50 ~0.80  玻璃面（深蓝黑，左上带柔和反光 + 一道细弧光）
      0.46 ~0.50  镜片压环（细亮环）
      <0.46       镜片（中心深色，弱同心反光）
    另加左上主高光点与右下弱反光。
    """
    px = img.load()
    W, H = img.size
    cx = float(cx)
    cy = float(cy)
    R = float(r)
    # 全部压到 30 以下：不上色，也不出现亮描边，只有比面板略亮的深色玻璃圈
    ring = [(1.00, 22.0), (0.972, 27.0), (0.93, 29.0), (0.895, 23.0), (0.875, 19.0)]
    glass = [(0.865, 20.0), (0.80, 26.0), (0.70, 25.0), (0.57, 22.0),
             (0.52, 34.0), (0.48, 28.0), (0.44, 13.0), (0.0, 17.0)]
    for Y in range(int(cy - R - 2), int(cy + R + 2) + 1):
        if Y < 0 or Y >= H:
            continue
        for X in range(int(cx - R - 2), int(cx + R + 2) + 1):
            if X < 0 or X >= W:
                continue
            dx = X + 0.5 - cx
            dy = Y + 0.5 - cy
            dist = math.hypot(dx, dy)
            rho = dist / R
            cov = 0.5 + (1.0 - rho) * R
            if cov <= 0:
                continue
            if cov > 1.0:
                cov = 1.0
            ux, uy = (dx / dist, dy / dist) if dist > 1e-6 else (0.0, 0.0)
            light = -(ux * 0.62 + uy * 0.78)       # 左上光源
            if rho >= 0.865:
                lum = _stops(ring, rho) + 5.0 * light * _smoothstep(0.865, 0.93, rho)
            else:
                lum = _stops(glass, rho)
                if 0.52 < rho < 0.865:
                    lum += 6.0 * _smoothstep(0.15, 1.0, light)
            # 玻璃左上的弧形高光
            if 0.56 < rho < 0.84:
                arc = (_smoothstep(0.56, 0.62, rho)
                       * (1.0 - _smoothstep(0.73, 0.82, rho))
                       * max(0.0, light) ** 2.5)
                lum = lum + (238.0 - lum) * 0.70 * arc
            # 主高光点（左上偏内）
            hx, hy = -0.30 * R, -0.33 * R
            hd = math.hypot(dx - hx, dy - hy) / (0.115 * R)
            if hd < 1.0:
                lum = lum + (255.0 - lum) * (1.0 - hd * hd) ** 0.5
            # 右下弱反光
            hx2, hy2 = 0.25 * R, 0.30 * R
            hd2 = math.hypot(dx - hx2, dy - hy2) / (0.06 * R)
            if hd2 < 1.0:
                lum = lum + (150.0 - lum) * (1.0 - hd2 * hd2) ** 0.5 * 0.5
            v = max(0.0, min(255.0, lum))
            dst = px[X, Y]
            a = cov
            nr = v * a + dst[0] * (1.0 - a)
            ng = v * a + dst[1] * (1.0 - a)
            nb = v * a + dst[2] * (1.0 - a)
            px[X, Y] = (int(round(nr)), int(round(ng)), int(round(nb)), dst[3])


def make_shell(landscape: bool):
    cw, ch = CONTENT["land" if landscape else "port"]
    if landscape:
        ml = mr = MARGIN_LAND_H
        mt = mb = MARGIN_LAND_V
    else:
        ml = mr = MARGIN_LAND_V
        mt = mb = MARGIN_LAND_H

    # 横屏画按键 → 左边/上边各外扩一条放按键（不覆盖机身外缘线）
    pad = KEY_PROTRUDE if landscape else 0
    ox = oy = pad

    w = cw + ml + mr + pad
    h = ch + mt + mb + pad

    S = SUPERSAMPLE
    # 1) 机身：整片黑玻璃（官方图实测 (13,14,14)，无宽金属环带）
    panel = vgrad((w - ox) * S, (h - oy) * S, [(0.0, PANEL_TOP), (1.0, PANEL_BOTTOM)])
    mask = Image.new("L", ((w - ox) * S, (h - oy) * S), 0)
    ImageDraw.Draw(mask).rounded_rectangle(
        [0, 0, (w - ox) * S - 1, (h - oy) * S - 1], radius=RADIUS_OUTER * S, fill=255)
    img = Image.new("RGBA", (w * S, h * S), (0, 0, 0, 0))
    img.paste(panel, (ox * S, oy * S), mask)

    d = ImageDraw.Draw(img)
    # 2) 外缘一圈后盖金属色细线（官方图实测：1~2px 的 (101,102,107)）
    d.rounded_rectangle(
        [ox * S, oy * S, (ox + w - ox) * S - 1, (oy + h - oy) * S - 1],
        radius=RADIUS_OUTER * S, outline=EDGE_LINE + (255,), width=EDGE_W * S)

    # 3) 挖出屏幕（完全透明）
    d.rounded_rectangle(
        [(ox + ml) * S, (oy + mt) * S, (ox + ml + cw) * S - 1, (oy + mt + ch) * S - 1],
        radius=RADIUS_INNER * S, fill=(0, 0, 0, 0))

    out = img.resize((w, h), Image.LANCZOS)

    # 4) 前摄 / 5) 侧面按键：画在降采样后的成图上（逐像素解析抗锯齿，比超采样后缩放更干净）
    if landscape:
        # 前摄在横屏上边框正中
        draw_camera(out, ox + (w - ox) // 2, oy + mt // 2, CAMERA_R)
        # 电源键 = 左边短边靠上（竖向）；音量键 = 上边长边靠左（横向），都画在机身外侧的 pad 里
        pwr_y0 = oy + round((h - oy) * KEY_PWR_Y_FRAC)
        pwr_len = round((h - oy) * KEY_PWR_LEN_FRAC)
        draw_metal_key(out, 0, pwr_y0, pad, pwr_y0 + pwr_len, 3.2, True)
        vol_x0 = ox + round((w - ox) * KEY_VOL_X_FRAC)
        vol_len = round((w - ox) * KEY_VOL_LEN_FRAC)
        draw_metal_key(out, vol_x0, 0, vol_x0 + vol_len, pad, 3.2, False)
    meta = {
        "with": cw,
        "height": ch,
        "leftMargin": ml + pad,
        "topMargin": mt + pad,
        "rightMargin": mr,
        "bottomMargin": mb,
    }
    return out, meta


def svg_round_rect(w, h, r):
    return (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{w}" height="{h}" '
        f'viewBox="0 0 {w} {h}">\n'
        f'  <path d="M {r},0 H {w - r} Q {w},0 {w},{r} V {h - r} '
        f'Q {w},{h} {w - r},{h} H {r} Q 0,{h} 0,{h - r} V {r} Q 0,0 {r},0 Z"/>\n'
        '</svg>\n'
    )


def main():
    out_dir = sys.argv[1] if len(sys.argv) > 1 else os.path.join(
        os.path.dirname(os.path.abspath(__file__)), "out")
    colors = os.environ.get("SHELL_COLORS", "BK").split(",")
    for c in colors:
        global _PAL, METAL_STOPS, KEY_STOPS, KEY_DARK_STOPS, RIM_LINE, EDGE_LINE, EDGE_HALO, CAMERA_RING
        _PAL = PALETTES[COLOR_KEYS[c]]
        METAL_STOPS = _PAL["metal"]
        KEY_STOPS = _PAL["key"]
        KEY_DARK_STOPS = _PAL["metal_dark"]
        RIM_LINE = _PAL["rim_line"]
        EDGE_LINE = _PAL["edge_line"]
        EDGE_HALO = _PAL["edge_halo"]
        CAMERA_RING = _PAL["cam_ring"]
        _write_color(out_dir, c)


def _write_color(out_dir, c):
    for landscape in (True, False):
        name = "land" if landscape else "port"
        d = os.path.join(out_dir, DEVICE, c, name)
        os.makedirs(d, exist_ok=True)
        img, meta = make_shell(landscape)
        img.save(os.path.join(d, "shell.png"))
        with open(os.path.join(d, "shell.json"), "w") as f:
            json.dump(meta, f)
        with open(os.path.join(d, "shell.svg"), "w") as f:
            f.write(svg_round_rect(meta["with"], meta["height"], RADIUS_INNER))
        print(name, img.size, meta)


if __name__ == "__main__":
    main()
