lx.on(lx.EVENT_NAMES.request, ({ info }) => catalog.search(info.query, info.page))
lx.send(lx.EVENT_NAMES.inited, { sources: {} })
