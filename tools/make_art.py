import os
from PIL import Image, ImageDraw

# 原图不在仓库里：用环境变量 AVATAR_SRC 指定，或把 _avatar_src.png 放在工程同级目录
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.environ.get("AVATAR_SRC") or os.path.join(os.path.dirname(ROOT), "_avatar_src.png")
RES = os.path.join(ROOT, "app", "src", "main", "res")
OUT = os.path.join(RES, "drawable-nodpi")


def cut_white(img, thresh=34):
    im = img.convert("RGBA")
    w, h = im.size
    seeds = [(0, 0), (w - 1, 0), (0, h - 1), (w - 1, h - 1), (w // 2, 0), (w // 2, h - 1)]
    for s in seeds:
        try:
            ImageDraw.floodfill(im, s, (255, 255, 255, 0), thresh=thresh)
        except Exception as e:
            print("floodfill fail", s, e)
    return im


def square_pad(im, pad_ratio=0.04):
    bbox = im.split()[-1].getbbox()
    if bbox:
        im = im.crop(bbox)
    w, h = im.size
    s = max(w, h)
    pad = int(s * pad_ratio)
    canvas = Image.new("RGBA", (s + pad * 2, s + pad * 2), (0, 0, 0, 0))
    canvas.paste(im, ((s - w) // 2 + pad, (s - h) // 2 + pad), im)
    return canvas


def fit(canvas_size, ratio):
    return int(canvas_size * ratio)


src = Image.open(SRC)
cut = cut_white(src)
W, H = cut.size
print("src", W, H)

os.makedirs(OUT, exist_ok=True)

# 1) 头像：把脑袋和上半身抠出来做圆形头像（整只塞进圆圈里看不清脸）
cx = W * 0.50
head_cx, head_cy = W * 0.50, H * 0.34
side = W * 0.66
box = (
    int(head_cx - side / 2),
    int(head_cy - side / 2),
    int(head_cx + side / 2),
    int(head_cy + side / 2),
)
box = (max(0, box[0]), max(0, box[1]), min(W, box[2]), min(H, box[3]))
head = cut.crop(box)
head = square_pad(head, 0.05)
head.resize((288, 288), Image.LANCZOS).save(os.path.join(OUT, "whale_face.png"), "PNG", optimize=True)
print("whale_face.png 288")

# 2) 全身图（对话页/README 用）
full = square_pad(cut, 0.03)
full.resize((512, 512), Image.LANCZOS).save(os.path.join(OUT, "whale_art.png"), "PNG", optimize=True)
print("whale_art.png 512")

# 3) 自适应图标前景：整只塞进 432 画布，占 76%
body = square_pad(cut, 0.0)
inner = fit(432, 0.76)
body = body.resize((inner, inner), Image.LANCZOS)
canvas = Image.new("RGBA", (432, 432), (0, 0, 0, 0))
canvas.paste(body, ((432 - inner) // 2, (432 - inner) // 2), body)
canvas.save(os.path.join(OUT, "whale_fore.png"), "PNG", optimize=True)
print("whale_fore.png 432")
print("done")
