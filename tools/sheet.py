"""Puts screenshots side by side, for checking by eye. Usage: python sheet.py <output> <height> <name> ..."""
import sys
from PIL import Image

out, height, names = sys.argv[1], int(sys.argv[2]), sys.argv[3:]
images = [Image.open(f"results/{name}.png").convert("RGB") for name in names]
images = [image.resize((image.width * height // image.height, height)) for image in images]
sheet = Image.new("RGB", (sum(image.width + 10 for image in images), height), "red")
x = 0
for image in images:
    sheet.paste(image, (x, 0))
    x += image.width + 10
sheet.save(f"results/{out}.png")
