// A static pair of contour ribbons. Draw once at double resolution, with no animation loop.
const canvas = document.getElementById("horizon");
const pen = canvas.getContext("2d");
pen.scale(2, 2);
const green = pen.createLinearGradient(0, 0, 1600, 0);
for (const [at, color] of [
  [0, "#228653"], [.16, "#4cd297"], [.34, "#19724d"], [.48, "#14513922"],
  [.52, "#14513922"], [.66, "#19724d"], [.84, "#4cd297"], [1, "#228653"]
]) green.addColorStop(at, color);

pen.strokeStyle = green;
pen.lineWidth = .85;
for (let i = 0; i <= 58; i++) {
  const t = i / 58;
  const arc = Math.sin(t * Math.PI);
  pen.globalAlpha = .46 - .38 * t;
  pen.beginPath();
  pen.moveTo(-10, 165 + 168 * t);
  pen.bezierCurveTo(215, -78 + 341 * t, 275, 357 - 228 * t, 540, 202 + 19 * t);
  pen.bezierCurveTo(790, 67 + 170 * t, 863, 348 - 265 * t, 1095, 187 + 41 * t);
  pen.bezierCurveTo(1300, 47 + 342 * t, 1410 - 160 * arc, 314 - 220 * t, 1610, 87 + 154 * t);
  pen.stroke();
}
