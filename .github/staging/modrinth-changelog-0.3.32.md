## Totem Nexus 0.3.32

- 新增干擾感知多點傳送：伺服器會比較直達與最多三個中繼節點的路線，仍以最短時間優先。
- 傳送路徑會計入沿線完整傳送陣結構造成的干擾；中繼段只計算距離傳送時間，不重複收取固定準備時間。
- 加入伺服器權威的路線報價、接受指紋、容量預約、端點載入、倒數與提交前重新驗證。
- 路線計算採用分 tick 工作預算、幾何快取與結構 epoch 失效，避免大型節點網路阻塞伺服器 tick。
- 補強容量拒絕單次通知、票券例外完整回滾、介面剩餘壽命預算，以及冷區塊載入與釋放驗證。

---

- Adds interference-aware multi-hop teleport routing. The server compares direct travel with routes containing up to three relay nodes while continuing to prefer the shortest total duration.
- Route interference accounts for every structural block in nearby teleport arrays. Relay legs add distance travel time without charging the fixed preparation time again.
- Adds server-authoritative route quotes, acceptance fingerprints, atomic capacity reservations, bounded endpoint loading, countdowns, and final pre-commit revalidation.
- Route planning uses per-tick work budgets, a bounded geometry cache, and structure epochs so large node networks do not block server ticks.
- Strengthens exact-once capacity rejection, exceptional ticket rollback, remaining-interface-lifetime admission, and real cold-chunk load/release coverage.
