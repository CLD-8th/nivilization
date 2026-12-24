
import { BrowserRouter, Routes, Route } from "react-router-dom";

import EntryPage from "./pages/EntryPage";
import SessionRoute from "./components/layout/SessionRoute";
import EliminationReplayPage from "./pages/EliminationReplayPage";
import GameReplayPage from "./pages/GameReplayPage";
import ReplayFilePage from "./pages/ReplayFilePage";

function App() {
    return (
        <BrowserRouter>
            <Routes>
                <Route path="/" element={<EntryPage />} />
                <Route path="/country" element={<SessionRoute page="country" />} />
                <Route path="/game" element={<SessionRoute page="game" />} />
                <Route path="/replay/elimination" element={<EliminationReplayPage />} />
                <Route path="/result" element={<SessionRoute page="result" />} />
                <Route path="/replay" element={<GameReplayPage />} />
                <Route path="/replay/file" element={<ReplayFilePage />} />
            </Routes>
        </BrowserRouter>
    );
}

export default App;
