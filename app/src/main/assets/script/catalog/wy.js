// Adapted from LX-N Music src/utils/musicSdk (Apache-2.0). See THIRD_PARTY_NOTICES.md.
const catalog = {
  limit: 30,
  async search(str, page = 1, limit = this.limit) {
    const url = `https://music.163.com/api/cloudsearch/pc?s=${encodeURIComponent(str)}&type=1&limit=${limit}&offset=${limit * (page - 1)}`
    const { body } = await httpFetch(url, { headers: { Referer: 'https://music.163.com/' } }).promise
    if (body.code !== 200) throw new Error('NetEase ' + body.code)
    const list = this.handleResult(body.result.songs || [])
    return { list, allPage: Math.ceil(body.result.songCount / limit) }
  },
  getSinger(singers) {
    return singers.map((singer) => singer.name).join('、')
  },
  handleResult(rawList) {
    if (!rawList) return [];

    return rawList.map(item => {

      const types = [];
      const _types = {};
      let size;

      if (item.hr) {
        size = sizeFormate(item.hr.size);
        types.push({ type: 'hires', size });
        _types.hires = { size };
      }
      if (item.sq) {
        size = sizeFormate(item.sq.size);
        types.push({ type: 'flac', size });
        _types.flac = { size };
      }
      if (item.h) {
        size = sizeFormate(item.h.size);
        types.push({ type: '320k', size });
        _types['320k'] = { size };
      }
      if (item.m && !_types['128k']) {
        size = sizeFormate(item.m.size);
        types.push({ type: '128k', size });
        _types['128k'] = { size };
      }
      if (item.l && !_types['128k']) {
        size = sizeFormate(item.l.size);
        types.push({ type: '128k', size });
        _types['128k'] = { size };
      }
      types.reverse();

      return {
        singer: this.getSinger(item.ar),
        artists: item.ar,
        name: item.name,
        fee: item.fee,
        alias: item.alia && item.alia.length ? item.alia[0] : '',
        albumName: item.al.name,
        albumId: item.al.id,
        trackNumber: item.no,
        year: item.publishTime > 0 ? new Date(item.publishTime).getUTCFullYear() : undefined,
        source: 'wy',
        interval: formatPlayTime(item.dt / 1000),
        songmid: item.id,
        img: item.al.picUrl,
        lrc: null,
        types,
        _types,
        typeUrl: {},
        meta: {
          songId: item.id,
          albumName: item.al.name,
          albumId: item.al.id,
          picUrl: item.al.picUrl,
          qualitys: types,
          _qualitys: _types,
          fee: item.fee,
          originCoverType: item.originCoverType,
          noCopyrightRcmd: item.noCopyrightRcmd,
          mv: item.mv,
        },
      }
    })
  },

}
