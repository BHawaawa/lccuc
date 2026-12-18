"""Generate the original pixel textures and vanilla-format models used by lccuc."""
from pathlib import Path
import json
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[1] / "src/main/resources"
ASSETS = ROOT / "assets/lccuc"

def write(relative, data):
    target = ROOT / relative
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

def texture(kind):
    image = Image.new("RGBA", (32, 32), (0, 0, 0, 0))
    draw = ImageDraw.Draw(image)
    dark, edge, cyan, white = "#142539", "#46667b", "#50e0d8", "#daf5fa"
    if kind in ("screen", "processor"):
        draw.rectangle((0, 0, 31, 31), fill=dark)
        draw.rectangle((0, 0, 31, 31), outline=edge, width=2)
        if kind == "screen":
            draw.rectangle((4, 4, 27, 25), fill="#203c52", outline=cyan)
            draw.line((8, 20, 13, 13, 17, 17, 23, 9), fill=cyan, width=2)
            draw.rectangle((12, 28, 19, 29), fill=cyan)
        else:
            for y in (5, 11, 17): draw.rectangle((5, y, 26, y + 2), fill=edge)
            draw.rectangle((5, 24, 10, 27), fill=cyan)
            draw.rectangle((14, 24, 26, 27), fill="#223e52")
    elif kind == "mouse":
        draw.rounded_rectangle((7, 2, 24, 29), radius=7, fill=dark, outline=edge, width=2)
        draw.line((8, 13, 23, 13), fill=edge)
        draw.line((16, 3, 16, 12), fill=edge)
        draw.rectangle((15, 5, 17, 10), fill=cyan)
    elif kind == "page_pen":
        draw.polygon([(20, 1), (27, 5), (12, 28), (6, 31), (7, 24)], fill=dark, outline=edge)
        draw.line((21, 6, 10, 24), fill=cyan, width=3)
        draw.polygon([(9, 25), (12, 27), (6, 31)], fill=white)
        draw.rectangle((20, 3, 23, 6), fill="#f6bd69")
    elif kind == "settings_wand":
        draw.line((6, 28, 22, 10), fill=edge, width=6)
        draw.line((6, 28, 22, 10), fill=dark, width=3)
        draw.rectangle((19, 3, 27, 11), fill=cyan)
        draw.rectangle((21, 5, 25, 9), fill=dark)
        for x, y in ((17, 2), (28, 14), (12, 7)):
            draw.line((x - 2, y, x + 2, y), fill=white)
            draw.line((x, y - 2, x, y + 2), fill=white)
    elif kind == "connection_tool":
        draw.line((6, 10, 6, 22, 24, 22, 24, 10), fill=edge, width=5)
        draw.line((6, 10, 6, 22, 24, 22, 24, 10), fill=cyan, width=2)
        for x in (2, 20):
            draw.rectangle((x, 3, x + 8, 11), fill=dark, outline=edge)
            draw.rectangle((x + 3, 0, x + 5, 3), fill=white)
            draw.rectangle((x + 2, 6, x + 6, 8), fill=cyan)
    return image

for name in ("screen", "processor", "mouse", "page_pen", "settings_wand", "connection_tool"):
    category = "block" if name in ("screen", "processor") else "item"
    target = ASSETS / f"textures/{category}/{name}.png"
    target.parent.mkdir(parents=True, exist_ok=True)
    texture(name).save(target)
    if category == "item":
        model = {"parent": "minecraft:item/generated", "textures": {"layer0": f"lccuc:item/{name}"}}
    else:
        model = {"parent": f"lccuc:block/{name}"}
        faces = {direction: {"texture": "#all"} for direction in ("north", "south", "east", "west", "up", "down")}
        block_model = {"parent": "minecraft:block/block", "textures": {"all": f"lccuc:block/{name}", "particle": f"lccuc:block/{name}"},
                       "elements": [{"from": [0, 0, 6] if name == "screen" else [0, 0, 0],
                                     "to": [16, 16, 10] if name == "screen" else [16, 16, 16], "faces": faces}]}
        if name == "screen":
            block_model["elements"] = []
            model = {"parent": "minecraft:item/generated", "textures": {"layer0": "lccuc:block/screen"}}
        write(f"assets/lccuc/models/block/{name}.json", block_model)
        write(f"assets/lccuc/blockstates/{name}.json", {"variants": {
            f"facing={direction}": {"model": f"lccuc:block/{name}", "y": rotation}
            for direction, rotation in (("north", 0), ("east", 90), ("south", 180), ("west", 270))}})
        write(f"data/lccuc/loot_tables/blocks/{name}.json", {"type": "minecraft:block", "pools": [{"rolls": 1,
            "entries": [{"type": "minecraft:item", "name": f"lccuc:{name}"}],
            "conditions": [{"condition": "minecraft:survives_explosion"}]}]})
    write(f"assets/lccuc/models/item/{name}.json", model)

translations = {
    "zh_cn": {"block.lccuc.screen": "屏幕", "block.lccuc.processor": "处理器", "item.lccuc.mouse": "鼠标",
              "item.lccuc.page_pen": "翻页笔", "item.lccuc.settings_wand": "设置棒", "item.lccuc.connection_tool": "连接工具",
              "itemGroup.lccuc.main": "灵创工艺"},
    "en_us": {"block.lccuc.screen": "Screen", "block.lccuc.processor": "Processor", "item.lccuc.mouse": "Mouse",
              "item.lccuc.page_pen": "Presentation Pen", "item.lccuc.settings_wand": "Settings Wand",
              "item.lccuc.connection_tool": "Connection Tool", "itemGroup.lccuc.main": "Lingchuang Craft"}
}
for locale, entries in translations.items(): write(f"assets/lccuc/lang/{locale}.json", entries)

recipes = {
    "screen": (["GGG", "GRG", "III"], {"G": "glass_pane", "R": "redstone", "I": "iron_ingot"}),
    "processor": (["III", "RQR", "III"], {"I": "iron_ingot", "R": "redstone", "Q": "quartz"}),
    "mouse": ([" B ", "IRI", " I "], {"B": "stone_button", "I": "iron_ingot", "R": "redstone"}),
    "page_pen": (["  R", " I ", "S  "], {"R": "redstone", "I": "iron_ingot", "S": "stick"}),
    "settings_wand": (["  Q", " S ", "S  "], {"Q": "quartz", "S": "stick"}),
    "connection_tool": (["I I", "R R", "RRR"], {"I": "iron_ingot", "R": "redstone"})
}
for name, (pattern, keys) in recipes.items():
    write(f"data/lccuc/recipes/{name}.json", {"type": "minecraft:crafting_shaped", "category": "misc",
        "pattern": pattern, "key": {key: {"item": "minecraft:" + value} for key, value in keys.items()},
        "result": {"item": "lccuc:" + name, "count": 1}})

image = Image.new("RGBA", (128, 128), "#0e1928")
image.paste(texture("screen").resize((96, 96), Image.Resampling.NEAREST), (16, 16))
image.save(ASSETS / "icon.png")
print("Generated lccuc textures, models, translations, recipes and loot tables.")

# A texture-only screen remains solid black until its first browser frame.
Image.new("RGBA", (2, 2), (0, 0, 0, 255)).save(ASSETS / "textures/block/screen_blank.png")
