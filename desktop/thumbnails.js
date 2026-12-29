// Some original tile images are only 34×34. Create a higher-resolution
// display copy on demand. Never change the library, user files or exports.
(() => {
  const cache = new Map();
  const size = 136;
  const canvas = document.createElement('canvas');
  canvas.width = canvas.height = size;
  const ctx = canvas.getContext('2d', {willReadFrequently: true});
  if (!ctx) return;
  document.addEventListener('load', event => {
    const img = event.target;
    if (!(img instanceof HTMLImageElement) || img.naturalWidth !== 34 ||
        img.naturalHeight !== 34 || !img.matches('.art img, .pad img') ||
        !img.src.startsWith('data:image/png;base64,') || img.src.length > 20000) return;
    const source = img.src;
    let url = cache.get(source);
    if (!url) {
      ctx.clearRect(0, 0, size, size);
      ctx.imageSmoothingQuality = 'high';
      ctx.drawImage(img, 0, 0, size, size);
      const frame = ctx.getImageData(0, 0, size, size);
      const pixels = frame.data;
      // Mild edge enhancement at half an original pixel, preserving transparency.
      const copy = pixels.slice();
      for (let y = 2; y < size - 2; y++) {
        for (let x = 2; x < size - 2; x++) {
          const i = (y * size + x) * 4;
          if (!copy[i+3]) continue;
          for (let c = i; c < i + 3; c++) {
            const nearby = (copy[c-8] + copy[c+8] + copy[c-8*size] + copy[c+8*size]) / 4;
            pixels[c] += Math.max(-18, Math.min(18, (copy[c] - nearby) * 0.8));
          }
        }
      }
      ctx.putImageData(frame, 0, 0);
      url = canvas.toDataURL();
      if (cache.size >= 64) cache.delete(cache.keys().next().value);
      cache.set(source, url);
    }
    img.src = url;
  }, true);
})();
