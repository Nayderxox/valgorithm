"use strict";

async function apiJson(url, options) {
  const res = await fetch(url, options);
  const data = await res.json();
  if (!res.ok) {
    throw new Error(data.detail || `HTTP ${res.status}`);
  }
  return data;
}

function setOutput(id, value) {
  const el = document.getElementById(id);
  el.textContent = typeof value === "string" ? value : JSON.stringify(value, null, 2);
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

document.getElementById("btn-seed").addEventListener("click", async () => {
  try {
    const data = await apiJson("/api/v1/ingest/seed", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        handle: document.getElementById("seed-handle").value,
        game: document.getElementById("seed-game").value,
        matchCount: Number(document.getElementById("seed-count").value),
        seed: Number(document.getElementById("seed-key").value),
        tiltPenalty: 0.22
      })
    });
    setOutput("out-seed", data);
    await refreshHealth();
  } catch (err) {
    setOutput("out-seed", err.message);
  }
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
        objectivePlanted: false,
        sideA: document.getElementById("p-side").value,
        skillDiffLogit: 0.15,
        loadoutA: 0.5,
        loadoutB: 0.5,
        tiltLogitPenaltyA: 0.0
      })
    });
    setOutput("out-price", data);
  } catch (err) {
    setOutput("out-price", err.message);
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
        skillDiffLogit: 0.0
      })
    });
    setOutput("out-econ", data);
  } catch (err) {
    setOutput("out-econ", err.message);
  }
});

document.getElementById("btn-tilt").addEventListener("click", async () => {
  try {
    const handle = encodeURIComponent(document.getElementById("t-handle").value);
    const data = await apiJson(`/api/v1/tilt/analysis?handle=${handle}`);
    setOutput("out-tilt", data);
  } catch (err) {
    setOutput("out-tilt", err.message);
  }
});

document.getElementById("btn-backtest").addEventListener("click", async () => {
  try {
    const data = await apiJson("/api/v1/backtest/run", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        handle: document.getElementById("b-handle").value,
        game: "VALORANT",
        seed: Number(document.getElementById("b-seed").value),
        startingBankroll: Number(document.getElementById("b-bankroll").value)
      })
    });
    const summary = data.map((r) => ({
      strategy: r.strategy,
      matches: r.totalMatches,
      bets: r.betsPlaced,
      brier: Number(r.calibration.brierScore.toFixed(4)),
      bss: Number(r.calibration.brierSkillScore.toFixed(4)),
      logLoss: Number(r.calibration.logLoss.toFixed(4)),
      ece: Number(r.calibration.ece10Bin.toFixed(4)),
      roiPct: Number((r.roi * 100).toFixed(2))
    }));
    setOutput("out-backtest", summary);
  } catch (err) {
    setOutput("out-backtest", err.message);
  }
});

refreshHealth();
