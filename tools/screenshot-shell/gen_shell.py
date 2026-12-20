#!/usr/bin/env python3
"""生成截图「带壳」用的壳素材（shell.png / shell.json / shell.svg）。

支持设备：小米平板 5 / 6 / 7 / 8 / 9 全系（含 Pro、S Pro、Max、Ultra）。
设备代号（Build.DEVICE）→ 壳几何分组见 DEVICES / GROUPS。

== 几何来源 ==
每个分组的屏幕分辨率、屏幕尺寸（英寸）、机身长宽（mm）来自官方参数页
（mi.com/global/product/*/specs 与国行参数页 / 太平洋产品库）。

横屏 content = 屏幕分辨率，竖屏 content = 横竖互换。
边框 px 的算法与小米平板 7（uke）一致：
  ppm = hypot(W, H) / (inch × 25.4)                # 每毫米像素数
  物理边框 = (机身长 − 屏宽mm) / 2 × ppm
  实际边框 = 物理边框 × 校准系数（uke 实测：横 0.8705、竖 0.8978）
uke 组算出来正好是 86 / 94 px（用户验收过的数值），其余分组按同一比例缩放。

圆角、前摄半径、按键凸出量、按键长度/位置都按 ppm 相对 uke 等比缩放
（uke：屏内圆角 48px、外圆角 124px、前摄半径 21px、按键凸出 10px、
  电源键长 172px、音量键长 258px、电源键距机身上边 262px、音量键距机身左边 344px）。

摄像头（前摄）画在横屏上边框正中；电源键画在左边（短边）靠上，音量键画在上边（长边）靠左。
竖屏不画前摄与按键（旋转方向不确定）。

输出目录结构（多设备；目录名 = 设备代号 Build.DEVICE）：
  out/<device>/BK/{land,port}/{shell.png, shell.json, shell.svg}

shell.json 字段名与 ShellInfoBean 一致（宽度字段就叫 "with"）。
额外附带 camX / camY / camR（前摄保护圆，App 上色时保证前摄不变色）；
Gson 解析 ShellInfoBean 时会忽略多余字段。
"""

import json
import math
import os
import sys

from PIL import Image, ImageDraw

# ---- 校准基准：小米平板 7（uke）的实测/验收值 ----
UKE = {
    "res": (3200, 2136), "inch": 11.2, "len": 251.22, "wid": 173.42,
    "margin_h": 86, "margin_v": 94,
    "r_inner": 48, "r_outer": 124,
    "cam_r": 21, "pad": 10,
    "pwr_len": 172, "vol_len": 258,
    "pwr_y0": 262, "vol_x0": 344,
    "edge_w": 6,
}
UKE_PPM = math.hypot(*UKE["res"]) / (UKE["inch"] * 25.4)
_UKE_PHYS_H = (UKE["len"] - UKE["res"][0] / UKE_PPM) / 2 * UKE_PPM
_UKE_PHYS_V = (UKE["wid"] - UKE["res"][1] / UKE_PPM) / 2 * UKE_PPM
KH = UKE["margin_h"] / _UKE_PHYS_H
KV = UKE["margin_v"] / _UKE_PHYS_V

# ---- 壳几何分组（res = 横屏屏幕分辨率；inch 屏幕对角线；len/wid 机身长/宽 mm） ----
GROUPS = {
    "pad5":      {"res": (2560, 1600), "inch": 11.0, "len": 254.69, "wid": 166.25},
    "pad5pro":   {"res": (2560, 1600), "inch": 11.0, "len": 254.86, "wid": 166.25},
    "pad5pro12": {"res": (2560, 1600), "inch": 12.4, "len": 284.96, "wid": 185.23},
    "pad6":      {"res": (2880, 1800), "inch": 11.0, "len": 253.95, "wid": 165.18},
    "pad6max":   {"res": (2880, 1800), "inch": 14.0, "len": 318.58, "wid": 206.1},
    "pad6s":     {"res": (3048, 2032), "inch": 12.4, "len": 278.7,  "wid": 191.58},
    "pad7":      {"res": (3200, 2136), "inch": 11.2, "len": 251.22, "wid": 173.42},
    "pad7ultra": {"res": (3200, 2136), "inch": 14.0, "len": 305.82, "wid": 207.47, "notch": True},
    "pad7s":     {"res": (3200, 2136), "inch": 12.5, "len": 279.14, "wid": 191.96},
    "pad9promax":{"res": (3408, 2272), "inch": 13.3, "len": 296.2,  "wid": 203.08},
    # ---- Redmi 平板 ----
    "redmipad":     {"res": (2000, 1200), "inch": 10.61, "len": 250.38, "wid": 157.98},
    "redmipadse":   {"res": (1920, 1200), "inch": 11.0,  "len": 255.53, "wid": 167.08},
    "redmipadse87": {"res": (1340, 800),  "inch": 8.7,   "len": 211.58, "wid": 125.48},
    "redmipadpro":  {"res": (2560, 1600), "inch": 12.1,  "len": 280.0,  "wid": 181.85},
    "redmipad2":    {"res": (2560, 1600), "inch": 11.0,  "len": 254.58, "wid": 166.04},
    "redmipad2se97":{"res": (2048, 1280), "inch": 9.7,   "len": 226.51, "wid": 147.97},
    "redmipad2pro": {"res": (2560, 1600), "inch": 12.1,  "len": 279.80, "wid": 181.65},
    "redmikpad":    {"res": (3008, 1880), "inch": 8.8,   "len": 205.13, "wid": 132.03},
    "redmikpad2":   {"res": (3008, 1880), "inch": 8.8,   "len": 204.98, "wid": 133.73},
}

# 设备代号（Build.DEVICE）→ (分组, 显示名)
DEVICES = {
    "nabu":     ("pad5",       "小米平板 5"),
    "elish":    ("pad5pro",    "小米平板 5 Pro"),
    "enuma":    ("pad5pro",    "小米平板 5 Pro 5G"),
    "dagu":     ("pad5pro12",  "小米平板 5 Pro 12.4"),
    "pipa":     ("pad6",       "小米平板 6"),
    "liuqin":   ("pad6",       "小米平板 6 Pro"),
    "yudi":     ("pad6max",    "小米平板 6 Max 14"),
    "sheng":    ("pad6s",      "小米平板 6S Pro 12.4"),
    "uke":      ("pad7",       "小米平板 7"),
    "muyu":     ("pad7",       "小米平板 7 Pro"),
    "jinghu":   ("pad7ultra",  "小米平板 7 Ultra"),
    "violin":   ("pad7s",      "小米平板 7S Pro 12.5"),
    "yupei":    ("pad7",       "小米平板 8 / 9"),
    "piano":    ("pad7",       "小米平板 8 Pro"),
    "shuntian": ("pad7s",      "小米平板 9 Pro"),
    "yingtian": ("pad9promax", "小米平板 9 Pro Max"),
    # ---- Redmi 平板 ----
    "yunluo": ("redmipad",      "红米 Pad"),
    "xun":    ("redmipadse",    "红米 Pad SE"),
    "flare":  ("redmipadse87",  "红米 Pad SE 8.7"),
    "spark":  ("redmipadse87",  "红米 Pad SE 8.7 4G"),
    "dizi":   ("redmipadpro",   "红米 Pad Pro"),
    "ruan":   ("redmipadpro",   "红米 Pad Pro 5G"),
    "taiko":  ("redmipad2",     "红米 Pad 2"),
    "koto":   ("redmipad2",     "红米 Pad 2 4G"),
    "guitar": ("redmipad2se97", "红米 Pad 2 9.7 / 2 SE"),
    "erhu":   ("redmipad2se97", "红米 Pad 2 9.7 4G / 2 SE 4G"),
    "flute":  ("redmipad2pro",  "红米 Pad 2 Pro"),
    "organ":  ("redmipad2pro",  "红米 Pad 2 Pro 5G"),
    "turner": ("redmikpad",     "红米 K Pad"),
    "yili":   ("redmikpad2",    "红米 K Pad 2"),
}


def geom(group):
    """按分组参数推导壳的全部像素参数（uke 组与验收值完全一致）。"""
    if group == "pad7":
        g = dict(UKE)
        g["cw"], g["ch"] = UKE["res"]
        g["ppm"] = UKE_PPM
        g["key_r"] = 3.2
        g["notch"] = False
        return g
    s = GROUPS[group]
    cw, ch = s["res"]
    ppm = math.hypot(cw, ch) / (s["inch"] * 25.4)
    scale = ppm / UKE_PPM
    phys_h = (s["len"] - cw / ppm) / 2 * ppm
    phys_v = (s["wid"] - ch / ppm) / 2 * ppm
    return {
        "cw": cw, "ch": ch, "ppm": ppm,
        "margin_h": round(phys_h * KH), "margin_v": round(phys_v * KV),
        "r_inner": round(UKE["r_inner"] * scale),
        "r_outer": round(UKE["r_outer"] * scale),
        "cam_r": round(UKE["cam_r"] * scale),
        "pad": max(7, round(UKE["pad"] * scale)),
        "pwr_len": round(UKE["pwr_len"] * scale),
        "vol_len": round(UKE["vol_len"] * scale),
        "pwr_y0": round(UKE["pwr_y0"] * scale),
        "vol_x0": round(UKE["vol_x0"] * scale),
        "edge_w": max(4, round(UKE["edge_w"] * scale)),
        "key_r": max(2.4, 3.2 * scale),
        "notch": s.get("notch", False),
    }


PANEL_TOP = (16, 17, 19)
PANEL_BOTTOM = (11, 12, 13)

# 官方图实测：黑版正面=整片纯黑玻璃 (13,14,14)，没有宽的金属环带；
# 只有最外缘一圈极细的轮廓线，以及侧边按键露出来的一点亮条。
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

SUPERSAMPLE = 3

_PAL = PALETTES[COLOR_NAME]
METAL_STOPS = _PAL["metal"]
KEY_STOPS = _PAL["key"]
KEY_DARK_STOPS = _PAL["metal_dark"]
RIM_LINE = _PAL["rim_line"]
EDGE_LINE = _PAL["edge_line"]
EDGE_HALO = _PAL["edge_halo"]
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



# 小米平板 7 Ultra 刘海宽度剖面：按小米商城官图逐行实测（t=0 刘海顶部、1 底部；值 = 该行宽/顶宽）
NOTCH_PROFILE = [
    (0.0000, 1.0000), (0.0231, 0.9969), (0.0809, 0.9694), (0.1387, 0.9589),
    (0.1965, 0.9502), (0.2543, 0.9462), (0.3121, 0.9426), (0.3700, 0.9367),
    (0.4278, 0.9291), (0.4856, 0.9226), (0.5434, 0.9184), (0.6012, 0.9127),
    (0.6590, 0.8991), (0.7168, 0.8886), (0.7746, 0.8715), (0.8324, 0.8551),
    (0.8902, 0.8231), (0.9480, 0.7834), (1.0000, 0.7720),
]


def _build_notch_table(n=2048):
    """单调三次 Hermite（Fritsch–Carlson）插值 + 两端切线为 0（顶部与边框平滑并入、
    底部圆滑收平），保证整条轮廓 C1 连续、无折角、无过冲。"""
    P = NOTCH_PROFILE
    m = len(P)
    ts = [p[0] for p in P]
    fs = [p[1] for p in P]
    d = [(fs[i + 1] - fs[i]) / (ts[i + 1] - ts[i]) for i in range(m - 1)]
    tang = [0.0] * m
    tang[0] = 0.0
    tang[-1] = 0.0
    for i in range(1, m - 1):
        if d[i - 1] * d[i] <= 0:
            tang[i] = 0.0
        else:
            w1 = 2 * (ts[i + 1] - ts[i]) + (ts[i] - ts[i - 1])
            w2 = (ts[i + 1] - ts[i]) + 2 * (ts[i] - ts[i - 1])
            tang[i] = (w1 + w2) / (w1 / d[i - 1] + w2 / d[i])
    # 限制切线幅度，保证单调
    for i in range(m - 1):
        if d[i] == 0:
            tang[i] = tang[i + 1] = 0.0
        else:
            a_ = tang[i] / d[i]
            b_ = tang[i + 1] / d[i]
            h_ = (a_ * a_ + b_ * b_) ** 0.5
            if h_ > 3.0:
                tau = 3.0 / h_
                tang[i] = tau * a_ * d[i]
                tang[i + 1] = tau * b_ * d[i]

    def eval_at(t):
        if t <= ts[0]:
            return fs[0]
        if t >= ts[-1]:
            return fs[-1]
        for i in range(m - 1):
            if t <= ts[i + 1]:
                h = ts[i + 1] - ts[i]
                u = (t - ts[i]) / h
                u2, u3 = u * u, u * u * u
                h00 = 2 * u3 - 3 * u2 + 1
                h10 = u3 - 2 * u2 + u
                h01 = -2 * u3 + 3 * u2
                h11 = u3 - u2
                return (h00 * fs[i] + h10 * h * tang[i] +
                        h01 * fs[i + 1] + h11 * h * tang[i + 1])
        return fs[-1]

    return [eval_at(i / n) for i in range(n + 1)]


_NOTCH_TABLE = _build_notch_table()


def _notch_width_frac(t):
    """平滑后的宽度占比：t = 0 顶部、1 底部。"""
    if t <= 0:
        return _NOTCH_TABLE[0]
    if t >= 1:
        return _NOTCH_TABLE[-1]
    n = len(_NOTCH_TABLE) - 1
    x = t * n
    i = int(x)
    f = x - i
    return _NOTCH_TABLE[i] * (1 - f) + _NOTCH_TABLE[i + 1] * f


def draw_notch_shape(img, cx, top_y, w_top, h, r=None, w_bot_ratio=None):
    """刘海屏（小米平板 7 Ultra）：上宽下窄、圆滑过渡的梯形刘海。

    尺寸/形状按小米商城官图实测（剖面表 NOTCH_PROFILE + 单调三次 Hermite 插值，
    两端切线为 0：顶部与上边框平滑并入、底部圆滑收平）。
    用独立 8× 超采样绘制轮廓再缩回，边缘抗锯齿干净。
    顶部与上边框融为一体（多画 4px 压进边框，避免接缝）。
    """
    SS = 8
    pad = 6
    patch_w = int(w_top) + pad * 2
    patch_h = int(h) + pad * 2 + 4
    pw, ph = patch_w * SS, patch_h * SS
    cxm = patch_w / 2.0
    yt = pad - 4          # 顶部（含压进上边框的 4px）
    left, right = [], []
    steps = int(h * SS * 3)
    for i in range(steps + 1):
        t = i / steps
        fy = yt + h * t
        half = w_top / 2.0 * _notch_width_frac(t)
        left.append(((cxm - half) * SS, fy * SS))
        right.append(((cxm + half) * SS, fy * SS))
    mask = Image.new("L", (pw, ph), 0)
    ImageDraw.Draw(mask).polygon(right + left[::-1], fill=255)
    patch = Image.new("RGBA", (pw, ph), (15, 16, 18, 0))
    patch.putalpha(mask)
    patch = patch.resize((patch_w, patch_h), Image.LANCZOS)
    img.alpha_composite(patch, (int(round(cx - patch_w / 2)), int(round(top_y - pad))))


def draw_sensor(img, cx, cy, r, glint=False):
    """刘海里的传感器/副摄：深色实心小圆 + 极细亮边（亮度全部 <30，不参与上色）。"""
    S = SUPERSAMPLE
    d = int(r * 2 + 6)
    patch = Image.new("RGBA", (d * S, d * S), (0, 0, 0, 0))
    dr = ImageDraw.Draw(patch)
    c = d * S / 2.0
    R = r * S
    dr.ellipse([c - R, c - R, c + R, c + R], fill=(7, 8, 10, 255),
               outline=(20, 22, 27, 255), width=max(1, int(R * 0.14)))
    dr.ellipse([c - R * 0.50, c - R * 0.50, c + R * 0.50, c + R * 0.50], fill=(4, 5, 7, 255))
    if glint:
        hr = max(1.0, R * 0.15)
        dr.ellipse([c - R * 0.35 - hr, c - R * 0.38 - hr,
                    c - R * 0.35 + hr, c - R * 0.38 + hr], fill=(26, 28, 34, 255))
    patch = patch.resize((d, d), Image.LANCZOS)
    img.alpha_composite(patch, (int(round(cx - d / 2)), int(round(cy - d / 2))))


def make_shell(landscape: bool, g):
    cw, ch = g["cw"], g["ch"]
    if not landscape:
        cw, ch = ch, cw
    ml = mr = g["margin_h"] if landscape else g["margin_v"]
    mt = mb = g["margin_v"] if landscape else g["margin_h"]
    edge_w = g["edge_w"]

    # 横屏画按键 → 左边/上边各外扩一条放按键（不覆盖机身外缘线）
    pad = g["pad"] if landscape else 0
    ox = oy = pad

    w = cw + ml + mr + pad
    h = ch + mt + mb + pad

    S = SUPERSAMPLE
    # 1) 机身：整片黑玻璃
    panel = vgrad((w - ox) * S, (h - oy) * S, [(0.0, PANEL_TOP), (1.0, PANEL_BOTTOM)])
    mask = Image.new("L", ((w - ox) * S, (h - oy) * S), 0)
    ImageDraw.Draw(mask).rounded_rectangle(
        [0, 0, (w - ox) * S - 1, (h - oy) * S - 1], radius=g["r_outer"] * S, fill=255)
    img = Image.new("RGBA", (w * S, h * S), (0, 0, 0, 0))
    img.paste(panel, (ox * S, oy * S), mask)

    d = ImageDraw.Draw(img)
    # 2) 外缘一圈细线
    d.rounded_rectangle(
        [ox * S, oy * S, (ox + w - ox) * S - 1, (oy + h - oy) * S - 1],
        radius=g["r_outer"] * S, outline=EDGE_LINE + (255,), width=edge_w * S)

    # 3) 挖出屏幕（完全透明）
    d.rounded_rectangle(
        [(ox + ml) * S, (oy + mt) * S, (ox + ml + cw) * S - 1, (oy + mt + ch) * S - 1],
        radius=g["r_inner"] * S, fill=(0, 0, 0, 0))

    out = img.resize((w, h), Image.LANCZOS)

    cam_x = cam_y = 0
    # 4) 前摄 / 5) 侧面按键：画在降采样后的成图上（逐像素解析抗锯齿）
    if landscape:
        cam_x = ox + (w - ox) // 2
        cam_y = oy + mt // 2
        if g.get("notch"):
            # 刘海屏（小米平板 7 Ultra）：屏幕上边缘中间向下凸出刘海，
            # 刘海里的前摄用和普通平板完全一样的 draw_camera 绘制 + 3D 人脸传感器小点
            # 尺寸按小米商城官图实测（截图 866×294 里刘海 125.5×17.1px，
            # 换算到壳 3200px 宽：顶部宽 509px、深 68px、底宽 436px（0.857）、底角圆角 24px）
            notch_w = round(g["cw"] * 0.159)                 # 顶部宽 509px
            notch_h = round(g["ch"] * 0.0318)                # 深 68px
            draw_notch_shape(out, cam_x, oy + mt, notch_w, notch_h)
            lens_r = round(notch_w * 0.047)                  # 前摄半径 ≈24px（官图实测）
            # 前摄镜头水平居中、偏刘海上沿（官图里镜头本体贴着屏幕上沿，上半在边框里）
            lens_x = ox + (w - ox) // 2
            lens_y = oy + mt + round(notch_h * 0.16)
            draw_camera(out, lens_x, lens_y, lens_r)
            # 镜头两侧的传感器：左边一颗较大（暗），右边一颗小点
            draw_sensor(out, lens_x - round(notch_w * 0.25), lens_y, round(notch_w * 0.040))
            draw_sensor(out, lens_x + round(notch_w * 0.287), lens_y, round(notch_w * 0.026), glint=False)
            cam_x, cam_y, g["cam_r"] = lens_x, lens_y, lens_r
        else:
            draw_camera(out, cam_x, cam_y, g["cam_r"])
        pwr_y0 = oy + g["pwr_y0"]
        draw_metal_key(out, 0, pwr_y0, pad, pwr_y0 + g["pwr_len"], g["key_r"], True)
        vol_x0 = ox + g["vol_x0"]
        draw_metal_key(out, vol_x0, 0, vol_x0 + g["vol_len"], pad, g["key_r"], False)
    meta = {
        "with": cw,
        "height": ch,
        "leftMargin": ml + pad,
        "topMargin": mt + pad,
        "rightMargin": mr,
        "bottomMargin": mb,
    }
    if landscape:
        # 前摄保护圆（App 上色时跳过：保证镜片/反光不变色）；刘海屏给 0 不需要
        meta["camX"] = cam_x
        meta["camY"] = cam_y
        meta["camR"] = g["cam_r"] + 7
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


def make_preview(shell_img, meta, out_path, scale_to=1800):
    """审核用预览：壳 + 渐变屏幕内容，缩放到适合查看的尺寸。"""
    W, H = shell_img.size
    # 屏幕内容渐变（横屏/竖屏通用，模拟壁纸）
    bg = Image.new("RGBA", (W, H), (210, 225, 245, 255))
    gd = ImageDraw.Draw(bg)
    top = (92, 150, 230, 255)
    bot = (235, 170, 220, 255)
    for y in range(meta["topMargin"], meta["topMargin"] + meta["height"]):
        t = (y - meta["topMargin"]) / max(1, meta["height"] - 1)
        c = tuple(int(top[i] + (bot[i] - top[i]) * t) for i in range(4))
        gd.line([meta["leftMargin"], y, meta["leftMargin"] + meta["with"], y], fill=c)
    bg.alpha_composite(shell_img)
    if W > scale_to:
        hh = round(H * scale_to / W)
        bg = bg.resize((scale_to, hh), Image.LANCZOS)
    bg.convert("RGB").save(out_path, quality=92)


def main():
    out_dir = sys.argv[1] if len(sys.argv) > 1 else os.path.join(
        os.path.dirname(os.path.abspath(__file__)), "out")
    colors = os.environ.get("SHELL_COLORS", "BK").split(",")
    preview_dir = os.environ.get("PREVIEW_DIR")
    global _PAL, METAL_STOPS, KEY_STOPS, KEY_DARK_STOPS, RIM_LINE, EDGE_LINE, EDGE_HALO, CAMERA_RING
    _PAL = PALETTES[COLOR_KEYS[colors[0]]]
    METAL_STOPS = _PAL["metal"]
    KEY_STOPS = _PAL["key"]
    KEY_DARK_STOPS = _PAL["metal_dark"]
    RIM_LINE = _PAL["rim_line"]
    EDGE_LINE = _PAL["edge_line"]
    EDGE_HALO = _PAL["edge_halo"]
    CAMERA_RING = _PAL["cam_ring"]

    # 同一分组的 PNG 只画一次，再拷给组内所有代号（省时间）
    cache = {}
    variants = ("land", "port", "land180", "port180")
    for dev, (group, label) in DEVICES.items():
        g = geom(group)
        if group not in cache:
            cache[group] = {}
        if "land" not in cache[group]:
            cache[group]["land"] = make_shell(True, g)
        if "port" not in cache[group]:
            # 竖屏 = 横屏整体顺时针旋转 90°（电源键到上边、音量键到右边、前摄到右边正中），
            # 保证竖屏也有按键/前摄，且与横屏是同一台机器的旋转关系。
            land_img, lm = cache[group]["land"]
            W, H = land_img.size
            rot = land_img.transpose(Image.ROTATE_270)
            pm = {
                "with": lm["height"],
                "height": lm["with"],
                "leftMargin": lm["bottomMargin"],
                "topMargin": lm["leftMargin"],
                "rightMargin": lm["topMargin"],
                "bottomMargin": lm["rightMargin"],
                "camX": H - 1 - lm["camY"],
                "camY": lm["camX"],
                "camR": lm["camR"],
            }
            cache[group]["port"] = (rot, pm)
        for base_name in ("land", "port"):
            rot_name = base_name + "180"
            if rot_name not in cache[group]:
                # 180° 旋转壳（给「旋转壳」按钮用：平板可 360° 转，截图方向不能区分正反）
                bi, bm = cache[group][base_name]
                Wb, Hb = bi.size
                r180 = bi.transpose(Image.ROTATE_180)
                m180 = {
                    "with": bm["with"],
                    "height": bm["height"],
                    "leftMargin": bm["rightMargin"],
                    "topMargin": bm["bottomMargin"],
                    "rightMargin": bm["leftMargin"],
                    "bottomMargin": bm["topMargin"],
                    "camX": Wb - 1 - bm["camX"],
                    "camY": Hb - 1 - bm["camY"],
                    "camR": bm["camR"],
                }
                cache[group][rot_name] = (r180, m180)
        for name in variants:
            img, meta = cache[group][name]
            for c in colors:
                d = os.path.join(out_dir, dev, c, name)
                os.makedirs(d, exist_ok=True)
                img.save(os.path.join(d, "shell.png"))
                with open(os.path.join(d, "shell.json"), "w") as f:
                    json.dump(meta, f)
                with open(os.path.join(d, "shell.svg"), "w") as f:
                    f.write(svg_round_rect(meta["with"], meta["height"], g["r_inner"]))
            if preview_dir and colors[0] == "BK":
                pv = os.path.join(preview_dir, "previews")
                raw = os.path.join(preview_dir, "raw")
                os.makedirs(pv, exist_ok=True)
                os.makedirs(raw, exist_ok=True)
                if name in ("land", "port") and not os.path.exists(os.path.join(pv, f"{dev}_{name}.jpg")):
                    make_preview(img, meta, os.path.join(pv, f"{dev}_{name}.jpg"))
                img.save(os.path.join(raw, f"{dev}_{name}.png"))
        print(f"{dev:9s} {group:10s} {label} land={cache[group]['land'][0].size} meta={cache[group]['land'][1]}")


if __name__ == "__main__":
    main()
