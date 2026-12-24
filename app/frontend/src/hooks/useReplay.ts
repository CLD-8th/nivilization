import { useEffect, useState } from "react";

export const REPLAY_SPEEDS = [0.5, 1, 2, 4, 8, 16] as const;
export type ReplaySpeed = typeof REPLAY_SPEEDS[number];

export function useReplay(duration: number) {
    const [position, setPosition] = useState(0);
    const [running, setRunning] = useState(false);
    const [speed, setSpeed] = useState<ReplaySpeed>(1);
    const elapsed = Math.min(position, duration);
    const playing = running && elapsed < duration;

    useEffect(() => {
        if (!playing) return;
        let previous = performance.now();
        const timer = window.setInterval(() => {
            const now = performance.now();
            const delta = (now - previous) * speed;
            previous = now;
            setPosition((value) => Math.min(duration, value + delta));
        }, 100);
        return () => window.clearInterval(timer);
    }, [duration, playing, speed]);

    function seek(value: number) {
        setRunning(false);
        setPosition(Math.max(0, Math.min(duration, value)));
    }
    function toggle() {
        if (playing) setRunning(false);
        else if (duration > 0) {
            if (elapsed >= duration) setPosition(0);
            setRunning(true);
        }
    }
    return { elapsed, playing, speed, setSpeed, seek, toggle };
}
