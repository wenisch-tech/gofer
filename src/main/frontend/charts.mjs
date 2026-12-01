import { BarController, BarElement, CategoryScale, Chart, Legend, LinearScale, Tooltip } from 'chart.js';

Chart.register(BarController, BarElement, CategoryScale, LinearScale, Tooltip, Legend);

function cssVar(name, fallback) {
  const value = getComputedStyle(document.documentElement).getPropertyValue(name).trim();
  return value || fallback;
}

/** Downloads per day as bars. Returns the chart so the caller can destroy it before drawing again. */
export function drawDownloads(canvas, points) {
  const dark = document.documentElement.dataset.theme === 'dark';
  const text = dark ? '#a39a88' : '#6b6355';
  const grid = dark ? 'rgba(241,235,221,.12)' : 'rgba(22,19,15,.14)';
  return new Chart(canvas, {
    type: 'bar',
    data: {
      labels: points.map((p) => p.date.slice(5)),
      datasets: [{
        label: 'Downloads',
        data: points.map((p) => p.downloads),
        backgroundColor: dark ? '#ff8a4c' : '#c2410c',
        borderRadius: 0,
        maxBarThickness: 28,
      }],
    },
    options: {
      responsive: true,
      maintainAspectRatio: false,
      // The page redraws on every live update; an animation frame outliving destroy() throws.
      animation: false,
      plugins: { legend: { display: false }, tooltip: { intersect: false } },
      scales: {
        x: { ticks: { color: text, maxRotation: 0, autoSkip: true }, grid: { display: false } },
        y: { beginAtZero: true, ticks: { color: text, precision: 0 }, grid: { color: grid } },
      },
    },
  });
}

export { cssVar };
