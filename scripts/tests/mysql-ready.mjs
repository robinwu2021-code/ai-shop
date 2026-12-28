import { execFileSync } from 'node:child_process';
import { setTimeout as delay } from 'node:timers/promises';

// 镜像初始化时的临时 mysqld 只开放套接字。容器内回环 TCP 能连到目标库才表明正式进程接管完毕。
export async function waitForMysql(container, database) {
    let cause;
    for (let attempt = 0; attempt < 60; attempt++) {
        try {
            const value = execFileSync('docker', ['exec', container, 'mysql', '--protocol=TCP',
                '--host=127.0.0.1', '-uroot', '-N', database, '-e', 'SELECT 1'],
                { encoding: 'utf8', stdio: 'pipe', timeout: 2000 });
            if (value.trim() === '1') return;
        } catch (error) {
            cause = error;
        }
        await delay(500);
    }
    throw new Error(`临时 MySQL 未就绪 ${container}/${database}`, { cause });
}
