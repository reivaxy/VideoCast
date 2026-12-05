#!/usr/bin/env python3
"""
Convert blue app icons to red for the 'full' flavor.
Processes all mipmap densities and creates red variants.
"""

import os
from PIL import Image
import colorsys

def rgb_to_hsv(rgb):
    """Convert RGB tuple to HSV"""
    r, g, b = [x / 255.0 for x in rgb[:3]]
    return colorsys.rgb_to_hsv(r, g, b)

def hsv_to_rgb(h, s, v):
    """Convert HSV to RGB tuple"""
    r, g, b = colorsys.hsv_to_rgb(h, s, v)
    return (int(r * 255), int(g * 255), int(b * 255))

def shift_blue_to_red(image):
    """
    Shift blue colors to red while preserving white and other colors.
    Uses HSV color space to shift hue from blue (~240°) to red (~0°).
    """
    # Convert to RGBA if not already
    if image.mode != 'RGBA':
        image = image.convert('RGBA')
    
    pixels = image.load()
    width, height = image.size
    
    for x in range(width):
        for y in range(height):
            r, g, b, a = pixels[x, y]
            
            # Skip fully transparent pixels
            if a == 0:
                continue
            
            # Convert to HSV
            h, s, v = rgb_to_hsv((r, g, b))
            
            # Check if this is a blue-ish color (hue between 200-280 degrees, normalized to 0-1)
            # Blue is around 240 degrees = 240/360 = 0.667
            # We'll target hues in the blue range
            if 0.5 < h < 0.85:  # Blue range in HSV
                # Shift to red (hue = 0)
                h = 0  # Red is at 0 degrees
            
            # Convert back to RGB
            new_r, new_g, new_b = hsv_to_rgb(h, s, v)
            pixels[x, y] = (new_r, new_g, new_b, a)
    
    return image

def process_icon_files():
    """Process all mipmap icon files and create red variants"""
    
    base_dir = r'f:\DEV\Android\Cast\app\src\main\res'
    output_dir = r'f:\DEV\Android\Cast\app\src\full\res'
    
    densities = ['mipmap-mdpi', 'mipmap-hdpi', 'mipmap-xhdpi', 'mipmap-xxhdpi', 'mipmap-xxxhdpi']
    icon_files = ['ic_launcher.webp', 'ic_launcher_foreground.webp', 'ic_launcher_round.webp']
    
    for density in densities:
        source_density_dir = os.path.join(base_dir, density)
        output_density_dir = os.path.join(output_dir, density)
        
        print(f"Processing {density}...")
        
        for icon_file in icon_files:
            source_path = os.path.join(source_density_dir, icon_file)
            output_path = os.path.join(output_density_dir, icon_file)
            
            if not os.path.exists(source_path):
                print(f"  ⚠ Skipping {icon_file} - file not found")
                continue
            
            try:
                # Load the image
                img = Image.open(source_path)
                
                # Convert blue to red
                red_img = shift_blue_to_red(img)
                
                # Save the converted image
                os.makedirs(output_density_dir, exist_ok=True)
                red_img.save(output_path, 'WEBP')
                
                print(f"  ✓ Created {icon_file}")
            except Exception as e:
                print(f"  ✗ Error processing {icon_file}: {e}")
    
    print("\n✓ Red icon conversion complete!")
    print(f"Red icons saved to: {output_dir}")

if __name__ == '__main__':
    print("Converting blue icons to red...")
    print("=" * 50)
    process_icon_files()
