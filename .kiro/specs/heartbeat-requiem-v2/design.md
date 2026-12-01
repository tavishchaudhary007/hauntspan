# Heartbeat Requiem v2: design

- `shared/src/.../core/night/NightScoreMapper.kt` (pure): `Genre`, `StageKind`, `ScoreUpdate`, `NightScoreMapper.map`,
  `inferStages`, `RequiemCacheKey`, `SessionGuard`, `ConnectGate`.
- Worker `/music`: relay, see requirements HRV2-1.
- Phone (not yet built): `LyriaClient` (OkHttp WebSocket, X-App-Token), `LivePlayer` (AudioTrack 48 kHz stereo),
  `AacRecorder` (MediaCodec to .m4a), `RequiemScene` (Canvas), `VideoExporter`.

## Wire format (from the Lyria RealTime docs, to be checked on a device)
Client: `{"setup":{"model":"models/lyria-realtime-exp"}}`, then `{"clientContent":{"weightedPrompts":[{"text","weight"}]}}`,
`{"musicGenerationConfig":{"bpm","density","brightness"}}`, `{"playbackControl":"PLAY"}`.
Server: `{"setupComplete":{}}`, `{"serverContent":{"audioChunks":[{"data":"<base64 pcm>"}]}}`.
The JS SDK builds these; the exact JSON field names are unverified. BPM changes need a context reset, so BPM is fixed.
A config update replaces the whole config, so every update carries bpm, density and brightness.

## Mapper
Segment i (0..29) plays at t = 3 s * i. Its update is sent at t - 2.5 s (clamped to 0). Per segment: HR is the mean
of the night slice, deviation = (hr - median) / median, density and brightness = 0.5 + 3 * deviation, smoothed
(0.6 old + 0.4 new) and clamped 0.2..0.8. Stage weight: 0.6 for the segment's stage, 0 for others, blended with the
previous segment (0.5 / 0.5). Spike accent: segments overlapping a spike get weight 0.2 + 0.4 * severity for the
spike text, and it applies to the 3 s segment containing the spike's mapped time.
