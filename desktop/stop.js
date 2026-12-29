// Both windows count the sources stopped by audio.stop(), including stacked
// copies and the editor preview. Microphone capture is a separate control.
(() => {
  const button = document.getElementById('stop');
  const badge = document.getElementById('stop-count');
  window.updateStopButton = (playing, preview = false) => {
    const total = playing.reduce((n, track) => n + track.count, preview ? 1 : 0);
    if (button.dataset.count === String(total)) return;
    button.dataset.count = String(total);
    button.classList.toggle('active', total > 0);
    badge.hidden = total === 0;
    badge.textContent = total ? String(total) : '';
    const mod = total % 100;
    const word = mod >= 11 && mod <= 14 ? 'звуков'
      : total % 10 === 1 ? 'звук' : [2, 3, 4].includes(total % 10) ? 'звука' : 'звуков';
    const label = total ? 'Остановить ' + total + ' ' + word : 'Стоп. Ничего не играет';
    button.setAttribute('aria-label', label);
    button.title = label + '. Микрофон управляется отдельно.';
  };
  window.updateStopButton([]);
})();
