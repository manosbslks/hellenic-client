async function throwIfFailed(response) {
    if (!response.ok) {
        throw {
            code: response.status,
            response: await response.text()
        };
    }
}

export async function get(url) {
    let response = await fetch(url);
    await throwIfFailed(response);
    return await response.json();
}

export async function getText(url) {
    let response = await fetch(url);
    await throwIfFailed(response);
    return await response.text();
}

async function write(method, url, body) {
    try {
        const response = await fetch(url, { method, body: JSON.stringify(body) });
        await throwIfFailed(response);
        const result = await response.json();
        window.dispatchEvent(new Event('hellenic-saved'));
        return result;
    } catch (error) {
        window.dispatchEvent(new Event('hellenic-failed'));
        throw error;
    }
}

export const post = (url, body) => write('POST', url, body);
export const put = (url, body) => write('PUT', url, body);
const remove = (url, body) => write('DELETE', url, body);
export { remove as delete }
