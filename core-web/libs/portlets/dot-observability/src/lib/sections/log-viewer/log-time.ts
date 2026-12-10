/** A timestamp in the browser's time zone as `yyyy-MM-dd HH:mm:ss.SSS`. */
export function formatLogTime(timestamp: number): string {
    const d = new Date(timestamp);
    const pad = (value: number, size = 2) => String(value).padStart(size, '0');

    return (
        `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ` +
        `${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}.${pad(d.getMilliseconds(), 3)}`
    );
}

/** A timestamp as an ISO-8601 instant, for `<time datetime>`. */
export function isoTime(timestamp: number): string {
    return new Date(timestamp).toISOString();
}
