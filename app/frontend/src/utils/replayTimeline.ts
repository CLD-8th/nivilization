// 리플레이 재생 시간축. 사건 사이의 빈 시간(봇이 멈춘 밤 등)을 그대로 기다리면 21시간짜리 판이 4배속으로도
// 5시간이 넘으므로, 사건 사이 간격을 최대 capMs로 줄여서 땅이 바뀌는 장면이 이어지게 한다.
// 같은 시각의 사건은 간격이 0이라 이전처럼 함께 나타난다. 화면의 시간 표시는 줄이기 전의 실제 게임 시간을 쓴다.
export const IDLE_GAP_CAP_MS = 1000;

export interface ReplayTimeline {
    /** i번째 사건이 나타나는 재생 시각(ms). 첫 사건은 1ms다(첫 기록 직전부터 재생). */
    positions: readonly number[];
    /** 전체 재생 길이(ms). 사건이 없으면 0 */
    duration: number;
    /** 재생 시각이 elapsed일 때까지 나타난 사건 수 */
    countAt(elapsed: number): number;
}

export function buildTimeline(times: readonly number[], capMs: number = IDLE_GAP_CAP_MS): ReplayTimeline {
    const positions: number[] = [];
    for (let i = 0; i < times.length; i++) {
        positions.push(i === 0 ? 1 : positions[i - 1] + Math.min(Math.max(times[i] - times[i - 1], 0), capMs));
    }
    return {
        positions,
        duration: positions.length ? positions[positions.length - 1] : 0,
        countAt(elapsed: number) {
            let lo = 0, hi = positions.length;
            while (lo < hi) {
                const mid = (lo + hi) >>> 1;
                if (positions[mid] <= elapsed) lo = mid + 1;
                else hi = mid;
            }
            return lo;
        },
    };
}
