(() => {
    if (window !== window.top || window.__aictForceZoom) return;
    window.__aictForceZoom = true;

    const viewportSelector = 'meta[name="viewport" i]';
    const scaleLimit = /^\s*(?:user-scalable|minimum-scale|maximum-scale)(?:\s*=|\s*$)/i;

    function allowZoom(meta) {
        if (!meta.matches(viewportSelector)) return;
        const directives = meta.content.split(/[,;]/);
        const allowed = directives.filter(directive => !scaleLimit.test(directive));
        if (allowed.length !== directives.length) meta.content = allowed.join(',');
    }

    document.querySelectorAll(viewportSelector).forEach(allowZoom);
    new MutationObserver(records => {
        for (const record of records) {
            if (record.type === 'attributes') {
                allowZoom(record.target);
                continue;
            }
            for (const node of record.addedNodes) {
                if (node.nodeType !== Node.ELEMENT_NODE) continue;
                allowZoom(node);
                node.querySelectorAll(viewportSelector).forEach(allowZoom);
            }
        }
    }).observe(document, {
        subtree: true,
        childList: true,
        attributes: true,
        attributeFilter: ['name', 'content'],
    });
})();
