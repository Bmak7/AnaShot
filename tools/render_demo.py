"""Rebuild the pilot-only HLS segments. Requires pycairo and ffmpeg with libx264."""
from math import cos, sin, pi
from pathlib import Path
import subprocess
import cairo

OUT = Path(__file__).resolve().parents[1] / "app/src/pilot/assets/match"
OUT.mkdir(parents=True, exist_ok=True)
FPS, SECONDS = 24, 16
players = [(77,270), (240,114), (206,230), (228,340), (236,438), (376,176),
           (410,288), (390,404), (585,132), (612,280), (550,384)]
passes = [2, 5, 8, 9, 10, 7, 6, 3, 2]


def player(i, t):
    x, y = players[i % 11]
    phase = t * 2 * pi / SECONDS
    x += (9 if i % 11 == 0 else 44) * sin(phase + .3 * i) + 10 * cos(phase * 3 + i)
    y += 19 * sin(phase * 2 + i)
    if i >= 11:
        x, y = 960 - x, 540 - y + 35
    return x, y


def render(camera, width, height):
    surface = cairo.ImageSurface(cairo.FORMAT_RGB24, width, height)
    out = OUT / f"{camera}%d.ts"
    cmd = ["ffmpeg", "-loglevel", "error", "-y", "-f", "rawvideo", "-s", f"{width}x{height}",
           "-pix_fmt", "bgra", "-r", str(FPS), "-i", "-", "-an", "-c:v", "libx264",
           "-pix_fmt", "yuv420p", "-preset", "fast", "-crf", "21", "-g", str(FPS*2),
           "-sc_threshold", "0", "-bf", "0", "-f", "segment", "-segment_time", "2", str(out)]
    with subprocess.Popen(cmd, stdin=subprocess.PIPE) as proc:
        for frame in range(SECONDS * FPS):
            t = frame / FPS
            j = int(t // 2)
            u = (t / 2) % 1
            w = (1 - cos(pi * u)) / 2
            ax, ay = player(passes[j], t)
            bx, by = player(passes[j+1], t)
            ball_x = ax + (bx-ax) * w + 15
            ball_y = ay + (by-ay) * w
            c = cairo.Context(surface)
            c.scale(width / 960, height / 540)
            if camera == "close":
                c.translate(480, 270)
                c.scale(1.53, 1.53)
                c.translate(-480 + (480-ball_x)*.7, -270 + (270-ball_y)*.7)

            def color(rgb, alpha=1):
                c.set_source_rgba(*[int(rgb[k:k+2], 16)/255 for k in (0, 2, 4)], alpha)

            def circle(x, y, radius):
                c.new_sub_path()
                c.arc(x, y, radius, 0, 2*pi)

            color("09282b")
            c.paint()
            for stripe in range(16):
                color("107459" if stripe % 2 else "116d55")
                c.rectangle(32 + 56*stripe, 12, 56, 516)
                c.fill()
            color("ebfff7", .78)
            c.set_line_width(1.75)
            c.rectangle(50, 24, 860, 492)
            c.move_to(480, 24)
            c.line_to(480, 516)
            circle(480, 270, 69)
            for x, d in [(50, 1), (910, -1)]:
                c.rectangle(x, 122, 132*d, 296)
                c.rectangle(x, 202, 45*d, 136)
                c.rectangle(x, 239, -13*d, 62)
                c.new_sub_path()
                angle = 0 if d > 0 else pi
                c.arc(x+91*d, 270, 69, angle-.93, angle+.93)
            c.stroke()
            for x in (141, 480, 819):
                circle(x, 270, 2.5)
                c.fill()
            for i in range(22):
                x, y = player(i, t)
                color("022029", .5)
                circle(x+1, y+3, 12)
                c.fill()
                color("f44657" if i < 11 else "2469f0")
                circle(x, y, 11)
                c.fill_preserve()
                color("ffffff")
                c.stroke()
                c.select_font_face("Lato", 0, 1)
                c.set_font_size(11)
                number = str(i % 11 + 1)
                c.move_to(x-c.text_extents(number).width/2-.5, y+4)
                c.show_text(number)
            color("072231", .5)
            circle(ball_x+1, ball_y+3, 6)
            c.fill()
            color("ffffff")
            circle(ball_x, ball_y - sin(pi*u)*6, 5.5)
            c.fill()
            color("101824")
            circle(ball_x, ball_y - sin(pi*u)*6, 2)
            c.fill()
            surface.flush()
            proc.stdin.write(surface.get_data())
    if proc.returncode:
        raise SystemExit(proc.returncode)


if __name__ == "__main__":
    render("wide", 1280, 720)
    render("close", 960, 540)
