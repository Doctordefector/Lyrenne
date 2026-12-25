// Points every download button straight at the newest file, so nobody has to pick one from GitHub's list.
// The links in the page already work without this: they name the release that was newest when it was written.
(() => {
    const links = [...document.querySelectorAll('a[data-file]')];
    for (const repo of new Set(links.map(a => a.dataset.repo || 'Lyrenne'))) {
        fetch(`https://api.github.com/repos/Doctordefector/${repo}/releases/latest`)
            .then(r => r.ok ? r.json() : Promise.reject(r.status))
            .then(release => {
                for (const a of links.filter(a => (a.dataset.repo || 'Lyrenne') === repo)) {
                    const file = release.assets.find(f => new RegExp(a.dataset.file).test(f.name));
                    if (file) a.href = file.browser_download_url;
                }
                document.querySelectorAll(`[data-version="${repo}"]`).forEach(el => el.textContent = release.tag_name.replace(/^v/, ''));
            })
            .catch(() => {});
    }

    document.querySelectorAll('button[data-copy]').forEach(b => b.addEventListener('click', async () => {
        const label = b.textContent;
        try { await navigator.clipboard.writeText(b.dataset.copy); b.textContent = 'Copied'; }
        catch { b.textContent = 'Press and hold the link to copy'; }
        setTimeout(() => b.textContent = label, 2500);
    }));

    const openHelp = () => {
        const help = location.hash && document.getElementById(location.hash.slice(1));
        if (help instanceof HTMLDetailsElement) help.open = true;
    };
    addEventListener('hashchange', openHelp);
    openHelp();

    const cards = document.querySelector('.downloads');
    if (!cards) return;
    const ua = navigator.userAgent;
    const touchMac = /Macintosh/.test(ua) && navigator.maxTouchPoints > 1; // how an iPad introduces itself
    const device = /iPhone|iPod/.test(ua) ? 'iphone'
        : /iPad/.test(ua) || touchMac ? 'ipad'
        : /Android/.test(ua) ? 'android'
        : /Windows/.test(ua) ? 'windows'
        : /Macintosh/.test(ua) ? 'mac'
        : /Linux|X11/.test(ua) ? 'linux' : null;
    if (device === 'iphone') document.getElementById('no-iphone').hidden = false;
    const card = cards.querySelector(`[data-device="${device}"]`);
    if (!card) return;
    cards.querySelector('.mine').classList.remove('mine');
    card.classList.add('mine');
    cards.prepend(card);
    card.querySelector('.card-context').textContent = 'Your device';
    document.querySelector('#hero .lux-frame-content').textContent = `Download for ${card.dataset.name}`;
})();
