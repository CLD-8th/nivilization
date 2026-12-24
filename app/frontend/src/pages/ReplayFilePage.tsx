import { useState, type ChangeEvent } from "react";
import { Link } from "react-router-dom";
import { Player, type Data } from "../components/game/LiveReplayViewer";
import { REPLAY_FILE_MAX_BYTES } from "../utils/replayFile";
import { parseReplayUploadFile } from "../utils/replayUploadFile";
import "./GameLifecycle.css";

type Loaded = { key: number; name: string; data: Data; countryId?: string };

// 판이 끝난 뒤 저장해 둔 기록 파일을 올려 서버 없이 리플레이를 본다.
function ReplayFilePage() {
    const [loaded, setLoaded] = useState<Loaded>();
    const [error, setError] = useState("");
    const [reading, setReading] = useState(false);

    async function handleFile(event: ChangeEvent<HTMLInputElement>) {
        const input = event.currentTarget;
        const file = input.files?.[0];
        input.value = "";
        if (!file) return;
        setError("");
        if (file.size > REPLAY_FILE_MAX_BYTES) {
            setError("파일이 너무 큽니다. 20MB 이하의 기록 파일만 올릴 수 있습니다.");
            return;
        }
        setReading(true);
        try {
            const data = parseReplayUploadFile(await file.text());
            setLoaded({ key: Date.now(), name: file.name, data, countryId: data.countryId });
        } catch (reason) {
            setLoaded(undefined);
            setError(reason instanceof Error ? reason.message : "리플레이 파일을 읽지 못했습니다.");
        } finally {
            setReading(false);
        }
    }

    if (loaded) return <Player key={loaded.key} data={loaded.data} countryId={loaded.countryId} />;
    return <main className="lifecycle-page lifecycle-center">
        <h1>리플레이 파일 올리기</h1>
        <p>판이 끝난 뒤 저장한 기록 파일(.json)을 올리면 그 판의 리플레이를 볼 수 있습니다.</p>
        <label className="lifecycle-primary" style={{ cursor: reading ? "wait" : "pointer", display: "inline-block", padding: "10px 18px" }}>
            {reading ? "파일을 읽는 중" : "기록 파일 선택"}
            <input type="file" accept="application/json,.json" onChange={handleFile} disabled={reading} style={{ display: "none" }} />
        </label>
        {error && <p role="alert">{error}</p>}
        <Link to="/">처음으로</Link>
    </main>;
}
export default ReplayFilePage;
