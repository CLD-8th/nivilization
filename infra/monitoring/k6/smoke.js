import http from 'k6/http';
import { check, sleep } from 'k6';

export const options = {
    vus: 1,
    duration: '30s',
    summaryTrendStats: [
        'avg', 'min', 'med', 'max',
        'p(90)', 'p(95)', 'p(99)'
    ],
    thresholds: {
        http_req_failed: ['rate<0.01'],
        http_req_duration: ['p(99)<200'],
        checks: ['rate==1'],
    },
};

export default function () {
    const res = http.get(
        'https://nivilization.<base_domain>/',
        { redirects: 0, timeout: '5s' }
    );

    check(res, {
        'status is 200': (r) => r.status === 200,
    });

    sleep(1);
}
