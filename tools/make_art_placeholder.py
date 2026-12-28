import os
import sys
from PIL import Image, ImageDraw

# 原图不在仓库里：用环境变量 AVATAR_SRC 指定
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.environ.get("AVATAR_SRC") or os.path.join(os.path.dirname(ROOT), "_whale_art", "whale_src.png")
RES = os.path.join(ROOT, "app", "src", "main", "res")


def cut_white(img: Image.Image, thresh: int = 30) -> Image.Image:
    im = img.convert("RGBA")
    w, h = im.size
    for seed in [(0, 0), (w - 1, 0), (0, h - 1), (w - 1, h - 1), (w // 2, 0), (w // 2, h - 1)]:
        try:
            ImageDraw.floodfill(im, seed, (255, 255, 255, 0), thresh=thresh)
        except Exception as e:
            print("floodfill fail", seed, e)
    return im


def trim(im: Image.Image, pad_ratio=0.02) -> Image.Image:
    bbox = im.split()[-1].getbbox()
    if not bbox:
        return im
    im = im.crop(bbox)
    w, h = im.size
    s = max(w, h)
    pad = int(s * pad_ratio)
    canvas = Image.new("RGBA", (s + pad * 2, s + pad * 2), (0, 0, 0, 0))
    canvas.paste(im, ((s - w) // 2 + pad, (s - h) // 2 + pad), im)
    return canvas


def save(im: Image.Image, path: str, size: int):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    im.resize((size, size), Image.LANCZOS).save(path, "PNG", optimize=True)
    print("wrote", path, size)


src = Image.open(SRC)
cut = cut_white(src, thresh=32)
tight = trim(cut, 0.03)

# 气泡/头像：留一点白边，圆形裁切时不会切到头发
face = trim(cut, 0.06)
save(face, os.path.join(RES, "drawable-nodpi", "whale_face.png"), 288)

# 自适应图标前景：432 画布，人物占 62%
canvas = Image.new("RGBA", (432, 432), (0, 0, 0, 0))
inner = int(432 * 0.68)
body = tight.resize((inner, inner), Image.LANCZOS)
canvas.paste(body, ((432 - inner) // 2, (432 - inner) // 2), body)
os.makedirs(os.path.join(RES, "drawable-nodpi"), exist_ok=True)
canvas.save(os.path.join(RES, "drawable-nodpi", "whale_fore.png"), "PNG", optimize=True)
print("wrote whale_fore.png 432")

# 留一张大图给对话页/关于页
save(tight, os.path.join(RES, "drawable-nodpi", "whale_art.png"), 512)
print("done")
