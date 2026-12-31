"use strict";

async function apiJson(url, options) {
  const res = await fetch(url, options);
  const data = await res.json();
  if (!res.ok) {
    throw new Error(data.detail || `HTTP ${res.status}`);
  }
  return data;
}

function renderKpis(containerId, items) {
  const el = document.getElementById(containerId);
  el.innerHTML = items
    .map(
      ([k, v, cls]) =>
        `<div class="kpi"><div class="k">${k}</div><div class="v ${cls || ""}">${v}</div></div>`
    )
    .join("");
}

function renderError(containerId, msg) {
  document.getElementById(containerId).innerHTML = `<div class="msg" style="color:#fca5a5">${msg}</div>`;
}

async function refreshHealth() {
  const pill = document.getElementById("health-pill");
  try {
    const h = await apiJson("/api/v1/health");
    pill.textContent = `UP · ${h.matches} matches · ${h.players} players`;
    pill.className = "pill ok";
  } catch (err) {
    pill.textContent = `ERR · ${err.message}`;
    pill.className = "pill err";
  }
}

function renderRatingSvg(snapshots) {
  const el = document.getElementById("chart-ratings");
  const elo = snapshots.filter((s) => s.engine === "ELO");
  const glicko = snapshots.filter((s) => s.engine === "GLICKO2");
  if (!elo.length && !glicko.length) {
    el.innerHTML = `<div class="msg">No rating snapshots found for handle.</div>`;
    return;
  }
  const w = 560;
  const h = 180;
  const pad = 34;
  const allVals = [
    ...elo.map((s) => s.rating),
    ...glicko.flatMap((s) => [s.rating - 2 * (s.rd || 0), s.rating + 2 * (s.rd || 0)]),
  ];
  const minY = Math.min(...allVals) - 20;
  const maxY = Math.max(...allVals) + 20;
  const n = Math.max(elo.length, glicko.length, 2);
  const sx = (i) => pad + (i / (n - 1)) * (w - 2 * pad);
  const sy = (v) => h - pad - ((v - minY) / Math.max(1, maxY - minY)) * (h - 2 * pad);

  let bandPath = "";
  if (glicko.length > 1) {
    const upper = glicko.map((s, i) => `${sx(i).toFixed(1)},${sy(s.rating + 2 * (s.rd || 0)).toFixed(1)}`);
    const lower = glicko
      .map((s, i) => `${sx(i).toFixed(1)},${sy(s.rating - 2 * (s.rd || 0)).toFixed(1)}`)
      .reverse();
    bandPath = `<polygon points="${upper.concat(lower).join(" ")}" fill="rgba(56,189,248,0.16)" />`;
  }
  const line = (arr, color) =>
    arr.length > 1
      ? `<polyline fill="none" stroke="${color}" stroke-width="2" points="${arr
          .map((s, i) => `${sx(i).toFixed(1)},${sy(s.rating).toFixed(1)}`)
          .join(" ")}" />`
      : "";

  const lastElo = elo.length ? elo[elo.length - 1].rating.toFixed(1) : "—";
  const lastG = glicko.length ? glicko[glicko.length - 1] : null;
  renderKpis("rating-kpis", [
    ["Matches Rated", n, "accent"],
    ["Final Elo", lastElo],
    ["Glicko-2 μ", lastG ? lastG.rating.toFixed(1) : "—", "good"],
    ["Glicko-2 RD (σ)", lastG ? `±${(lastG.rd || 0).toFixed(1)}` : "—"],
  ]);

  el.innerHTML = `<svg viewBox="0 0 ${w} ${h}">
    <line x1="${pad}" y1="${sy(1500).toFixed(1)}" x2="${w - pad}" y2="${sy(1500).toFixed(1)}" stroke="#334155" stroke-dasharray="4 4"/>
    ${bandPath}
    ${line(elo, "#f59e0b")}
    ${line(glicko, "#38bdf8")}
    <text x="${pad}" y="14" fill="#38bdf8" font-size="11">Glicko-2 μ ± 2·RD</text>
    <text x="${pad + 125}" y="14" fill="#f59e0b" font-size="11">Elo</text>
    <text x="${w - pad - 55}" y="${h - 8}" fill="#94a3b8" font-size="10">n=${n}</text>
  </svg>`;
}

function renderBarChartSvg(containerId, entries, color) {
  const el = document.getElementById(containerId);
  const w = 520;
  const h = 160;
  const padL = 95;
  const padR = 56;
  const rowH = Math.min(28, (h - 20) / Math.max(1, entries.length));
  const maxV = Math.max(0.01, ...entries.map((e) => e[1]));
  const bars = entries
    .map(([label, val, highlight], idx) => {
      const y = 12 + idx * rowH;
      const bw = ((val / maxV) * (w - padL - padR)).toFixed(1);
      const fill = highlight ? "#22c55e" : color;
      return `
        <text x="${padL - 8}" y="${y + 14}" text-anchor="end" fill="#cbd5e1" font-size="11">${label}</text>
        <rect x="${padL}" y="${y + 3}" width="${bw}" height="${rowH - 8}" rx="3" fill="${fill}"/>
        <text x="${padL + Number(bw) + 6}" y="${y + 14}" fill="#e2e8f0" font-size="11">${(val * 100).toFixed(2)}%</text>`;
    })
    .join("");
  el.innerHTML = `<svg viewBox="0 0 ${w} ${h}">${bars}</svg>`;
}

function renderTiltSvg(report) {
  const el = document.getElementById("chart-tilt");
  const buckets = report.baseReport.buckets;
  const w = 540;
  const h = 185;
  const pad = 34;
  const stepX = (w - 2 * pad) / Math.max(1, buckets.length);
  const sy = (p) => h - pad - p * (h - 2 * pad);

  const items = buckets
    .map((b, i) => {
      const cx = pad + stepX * (i + 0.5);
      const yP = sy(b.winRate);
      const yLo = sy(b.ciLower);
      const yHi = sy(b.ciUpper);
      return `
        <line x1="${cx}" y1="${yLo.toFixed(1)}" x2="${cx}" y2="${yHi.toFixed(1)}" stroke="#94a3b8" stroke-width="2"/>
        <line x1="${cx - 6}" y1="${yLo.toFixed(1)}" x2="${cx + 6}" y2="${yLo.toFixed(1)}" stroke="#94a3b8" stroke-width="1.5"/>
        <line x1="${cx - 6}" y1="${yHi.toFixed(1)}" x2="${cx + 6}" y2="${yHi.toFixed(1)}" stroke="#94a3b8" stroke-width="1.5"/>
        <circle cx="${cx}" cy="${yP.toFixed(1)}" r="5" fill="${i >= 2 ? "#f97316" : "#38bdf8"}"/>
        <text x="${cx}" y="${h - 10}" text-anchor="middle" fill="#cbd5e1" font-size="11">L${b.label} (${b.games})</text>
        <text x="${cx}" y="${Math.max(14, yHi - 6).toFixed(1)}" text-anchor="middle" fill="#e2e8f0" font-size="10">${(b.winRate * 100).toFixed(0)}%</text>`;
    })
    .join("");

  el.innerHTML = `<svg viewBox="0 0 ${w} ${h}">
    <line x1="${pad}" y1="${sy(0.5)}" x2="${w - pad}" y2="${sy(0.5)}" stroke="#334155" stroke-dasharray="4 4"/>
    ${items}
    <text x="${pad}" y="13" fill="#94a3b8" font-size="10">Win Rate ± 95% Wilson CI by Prior Loss Streak</text>
  </svg>`;
}

function renderEquitySvg(results) {
  const el = document.getElementById("chart-equity");
  const colors = {
    RAW_ELO: "#f59e0b",
    GLICKO2_MARKOV_TILT: "#38bdf8",
    GLICKO2_HAWKES_TILT: "#22c55e",
    MARKET_IMPLIED: "#64748b",
  };
  const w = 580;
  const h = 190;
  const pad = 34;
  const allY = results.flatMap((r) => r.equityCurve || [r.startingBankroll]);
  const minY = Math.min(...allY) * 0.98;
  const maxY = Math.max(...allY) * 1.02;
  const maxN = Math.max(2, ...results.map((r) => (r.equityCurve || []).length));
  const sx = (i) => pad + (i / (maxN - 1)) * (w - 2 * pad);
  const sy = (v) => h - pad - ((v - minY) / Math.max(1, maxY - minY)) * (h - 2 * pad);

  const lines = results
    .map((r) => {
      const pts = (r.equityCurve || [])
        .map((v, i) => `${sx(i).toFixed(1)},${sy(v).toFixed(1)}`)
        .join(" ");
      return `<polyline fill="none" stroke="${colors[r.strategy] || "#fff"}" stroke-width="2" points="${pts}"/>`;
    })
    .join("");
  const legend = results
    .map(
      (r, idx) =>
        `<text x="${pad + idx * 135}" y="14" fill="${colors[r.strategy]}" font-size="10">${r.strategy}</text>`
    )
    .join("");

  el.innerHTML = `<svg viewBox="0 0 ${w} ${h}">
    <line x1="${pad}" y1="${sy(results[0].startingBankroll).toFixed(1)}" x2="${w - pad}" y2="${sy(results[0].startingBankroll).toFixed(1)}" stroke="#334155" stroke-dasharray="4 4"/>
    ${lines}
    ${legend}
  </svg>`;
}

function renderReliabilitySvg(bins) {
  const el = document.getElementById("chart-reliability");
  const w = 340;
  const h = 190;
  const pad = 30;
  const sx = (p) => pad + p * (w - 2 * pad);
  const sy = (p) => h - pad - p * (h - 2 * pad);
  const nonEmpty = (bins || []).filter((b) => b.count > 0);
  const pts = nonEmpty.map((b) => `${sx(b.avgPredicted).toFixed(1)},${sy(b.empiricalRate).toFixed(1)}`).join(" ");
  const dots = nonEmpty
    .map(
      (b) =>
        `<circle cx="${sx(b.avgPredicted).toFixed(1)}" cy="${sy(b.empiricalRate).toFixed(1)}" r="${Math.min(7, 2.5 + Math.sqrt(b.count) * 0.6).toFixed(1)}" fill="#22c55e" stroke="#0b1320"/>`
    )
    .join("");
  el.innerHTML = `<svg viewBox="0 0 ${w} ${h}">
    <line x1="${sx(0)}" y1="${sy(0)}" x2="${sx(1)}" y2="${sy(1)}" stroke="#475569" stroke-dasharray="4 4"/>
    <polyline fill="none" stroke="#38bdf8" stroke-width="2" points="${pts}"/>
    ${dots}
    <text x="${pad}" y="13" fill="#94a3b8" font-size="10">Perfect Calibration Diagonal vs Observed</text>
  </svg>`;
}

async function loadRatings(handle) {
  try {
    const snaps = await apiJson(`/api/v1/players/${encodeURIComponent(handle)}/ratings`);
    renderRatingSvg(snaps);
  } catch (err) {
    renderError("chart-ratings", err.message);
  }
}

document.getElementById("btn-load-real").addEventListener("click", async () => {
  try {
    const data = await apiJson("/api/v1/ingest/samples", { method: "POST" });
    document.getElementById("t-handle").value = "RealR6History";
    document.getElementById("b-handle").value = "RealR6History";
    document.getElementById("b-game").value = "R6_SIEGE";
    await refreshHealth();
    await loadRatings("RealR6History");
    renderKpis("rating-kpis", [
      ["Real R6 Loaded", data[0].ingestedMatches, "good"],
      ["Real Val Loaded", data[1].ingestedMatches, "accent"],
    ]);
  } catch (err) {
    renderError("chart-ratings", err.message);
  }
});

document.getElementById("btn-seed").addEventListener("click", async () => {
  try {
    const handle = document.getElementById("seed-handle").value;
    await apiJson("/api/v1/ingest/seed", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        handle,
        game: document.getElementById("seed-game").value,
        matchCount: Number(document.getElementById("seed-count").value),
        seed: Number(document.getElementById("seed-key").value),
        tiltPenalty: 0.22,
      }),
    });
    await refreshHealth();
    await loadRatings(handle);
  } catch (err) {
    renderError("chart-ratings", err.message);
  }
});

document.getElementById("btn-ratings").addEventListener("click", () => {
  loadRatings(document.getElementById("seed-handle").value);
});

document.getElementById("btn-price").addEventListener("click", async () => {
  try {
    const data = await apiJson("/api/v1/pricing/live", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        format: document.getElementById("p-format").value,
        scoreA: Number(document.getElementById("p-scoreA").value),
        scoreB: Number(document.getElementById("p-scoreB").value),
        aliveA: Number(document.getElementById("p-aliveA").value),
        aliveB: Number(document.getElementById("p-aliveB").value),
        objectivePlanted: document.getElementById("p-planted").checked,
        sideA: document.getElementById("p-side").value,
        skillDiffLogit: 0.15,
        loadoutA: 0.5,
        loadoutB: 0.5,
        tiltLogitPenaltyA: Number(document.getElementById("p-tilt").value),
      }),
    });
    renderKpis("price-kpis", [
      ["Round Win Prob", `${(data.roundWinProb * 100).toFixed(2)}%`, "accent"],
      ["Live Match Prob", `${(data.matchWinProb * 100).toFixed(2)}%`, data.matchWinProb >= 0.5 ? "good" : "bad"],
      ["Fair Odds (A)", `${data.fairDecimalOdds.toFixed(2)}x`],
      ["OT Win Prob", `${(data.overtimeWinProb * 100).toFixed(2)}%`],
    ]);
    document.getElementById("price-bar-wrap").innerHTML = `
      <div class="prob-bar">
        <div class="prob-fill-a" style="width:${(data.matchWinProb * 100).toFixed(1)}%"></div>
        <div class="prob-fill-b"></div>
      </div>`;
  } catch (err) {
    renderError("price-bar-wrap", err.message);
  }
});

document.getElementById("btn-econ").addEventListener("click", async () => {
  try {
    const data = await apiJson("/api/v1/economy/recommend", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        credits: Number(document.getElementById("e-credits").value),
        lossTier: Number(document.getElementById("e-tier").value),
        scoreA: Number(document.getElementById("e-scoreA").value),
        scoreB: Number(document.getElementById("e-scoreB").value),
        remainingRoundsInHalf: Number(document.getElementById("e-rem").value),
        sideA: "ATTACK",
        skillDiffLogit: 0.0,
      }),
    });
    renderKpis("econ-kpis", [
      ["Optimal 4D DP Buy", data.bestAction, "good"],
      ["Match Win EV", `${(data.expectedValue * 100).toFixed(2)}%`, "accent"],
      ["Compute", `${data.computeMicros} µs`],
    ]);
    const entries = Object.entries(data.actionEvs).map(([k, v]) => [k, v, k === data.bestAction]);
    renderBarChartSvg("chart-econ", entries, "#38bdf8");
  } catch (err) {
    renderError("chart-econ", err.message);
  }
});

document.getElementById("btn-nash").addEventListener("click", async () => {
  try {
    const rem = Math.min(6, Math.max(1, Number(document.getElementById("e-rem").value)));
    const data = await apiJson("/api/v1/economy/nash", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        creditsA: Number(document.getElementById("e-credits").value),
        lossTierA: Number(document.getElementById("e-tier").value),
        creditsB: Number(document.getElementById("e-opp-credits").value),
        lossTierB: 0,
        remainingRoundsInHalf: rem,
        sideA: "ATTACK",
        skillDiffLogit: 0.0,
      }),
    });
    renderKpis("econ-kpis", [
      ["Nash Primary", data.primaryAction, "good"],
      ["Eq. Round Rate", `${(data.equilibriumWinRate * 100).toFixed(2)}%`, "accent"],
      ["Exploitability", data.exploitabilityGap.toFixed(5)],
      ["Compute", `${data.computeMicros} µs`],
    ]);
    const entries = Object.entries(data.teamAMixedStrategy).map(([k, v]) => [k, v, k === data.primaryAction]);
    renderBarChartSvg("chart-econ", entries, "#a78bfa");
  } catch (err) {
    renderError("chart-econ", err.message);
  }
});

document.getElementById("btn-tilt").addEventListener("click", async () => {
  try {
    const handle = encodeURIComponent(document.getElementById("t-handle").value);
    const data = await apiJson(`/api/v1/tilt/hawkes?handle=${handle}`);
    const hc = data.hawkesCoefficients;
    const zt = data.baseReport.coldVsTiltedTest;
    renderKpis("tilt-kpis", [
      ["Hawkes β (τ=3h)", hc.hawkesWeight.toFixed(3), hc.hawkesWeight < 0 ? "bad" : "accent"],
      ["Streak β", hc.streakWeight.toFixed(3)],
      ["Mean λ_tilt", data.meanHawkesIntensity.toFixed(2)],
      ["Cold vs Tilted p", zt.pValue.toFixed(4), zt.significantAt005 ? "bad" : "good"],
    ]);
    renderTiltSvg(data);
  } catch (err) {
    renderError("chart-tilt", err.message);
  }
});

document.getElementById("btn-backtest").addEventListener("click", async () => {
  try {
    const data = await apiJson("/api/v1/backtest/run", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        handle: document.getElementById("b-handle").value,
        game: document.getElementById("b-game").value,
        seed: Number(document.getElementById("b-seed").value),
        startingBankroll: Number(document.getElementById("b-bankroll").value),
      }),
    });
    const rows = data
      .map(
        (r) => `<tr>
          <td>${r.strategy}</td>
          <td>${r.totalMatches}</td>
          <td>${r.betsPlaced}</td>
          <td>${r.calibration.brierScore.toFixed(4)}</td>
          <td>${r.calibration.brierSkillScore.toFixed(4)}</td>
          <td>${r.calibration.logLoss.toFixed(4)}</td>
          <td>${r.calibration.ece10Bin.toFixed(4)}</td>
          <td style="color:${r.roi >= 0 ? "#22c55e" : "#ef4444"}">${(r.roi * 100).toFixed(2)}%</td>
          <td>${r.sharpeRatio.toFixed(3)}</td>
          <td>${(r.maxDrawdown * 100).toFixed(2)}%</td>
        </tr>`
      )
      .join("");
    document.getElementById("bt-table-wrap").innerHTML = `<table>
      <thead><tr><th>Strategy</th><th>Matches</th><th>Bets</th><th>Brier</th><th>BSS</th><th>LogLoss</th><th>ECE</th><th>ROI</th><th>Sharpe</th><th>MaxDD</th></tr></thead>
      <tbody>${rows}</tbody>
    </table>`;
    renderEquitySvg(data);
    const hawkes = data.find((r) => r.strategy === "GLICKO2_HAWKES_TILT") || data[0];
    renderReliabilitySvg(hawkes.calibration.reliabilityBins);
  } catch (err) {
    renderError("bt-table-wrap", err.message);
  }
});

refreshHealth();
