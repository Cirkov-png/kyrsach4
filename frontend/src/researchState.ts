// A false legacy partial flag records no known truncation, not proven completeness.
export function coverageLabel(partial?: boolean) {
  return partial === true ? 'Неполная выборка' : 'Полнота источника неизвестна'
}

export function overviewStep(allowed: boolean, sourceCount: number, hasData: boolean) {
  if (!allowed) return { href: '#consents', label: 'Настроить согласия', title: 'Сначала — разрешение на анализ', description: 'В разделе согласий разрешите анализ данных. Затем здесь можно будет добавить публикации и получить отчёт.' }
  if (!sourceCount) return { href: '#sources', label: 'Добавить источник', title: 'Начните с публикаций', description: 'Загрузите JSON-архив своих записей или подключите свой разрешённый профиль Bluesky / Mastodon. Происхождение данных сохранится в отчёте.' }
  if (!hasData) return { href: '#sources', label: 'Открыть источники', title: 'В источниках пока нет публикаций', description: 'Откройте существующий источник и загрузите публикации перед расчётом.' }
  return { href: '#analyses', label: 'Новый анализ', title: 'Данные готовы к расчёту', description: 'Выберите источник и период UTC.' }
}

export function requestedPeriod(from: string | null, to: string | null) {
  if (!from && !to) return 'Весь доступный период'
  const stamp = (value: string) => {
    const iso = new Date(value).toISOString()
    return `${iso.slice(8, 10)}.${iso.slice(5, 7)}.${iso.slice(0, 4)} ${iso.slice(11, 16)}${iso.slice(17, 23) === '00.000' ? '' : ':' + iso.slice(17, 23)}`
  }
  return `${from ? stamp(from) + ' ≤ ' : ''}t${to ? ' < ' + stamp(to) : ''} UTC`
}
