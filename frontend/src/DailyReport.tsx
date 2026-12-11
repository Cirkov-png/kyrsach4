import { useId, useRef, useState } from 'react'
import { type ActivityDay } from './analysisApi'
import { exactCount, number } from './analysisUtils'
import { dailySeries, type DailyMode } from './dailySeries'

const modes: { key: DailyMode; label: string; unit: string }[] = [
  { key: 'posts', label: 'Публикации', unit: 'Публикаций, шт.' },
  { key: 'likes', label: 'Нравится', unit: 'Отметок «Нравится», шт.' },
  { key: 'replies', label: 'Ответы', unit: 'Ответов, шт.' },
  { key: 'reposts', label: 'Репосты', unit: 'Репостов, шт.' },
]
const integer = new Intl.NumberFormat('ru')

export function DailyReport({ days }: { days: ActivityDay[] }) {
  const [mode, setMode] = useState<DailyMode>('posts')
  const titleId = useId(), descriptionId = useId(), selectId = useId(), tableId = useId()
  const details = useRef<HTMLDetailsElement>(null)
  const series = dailySeries(days, mode)
  const selected = modes.find(item => item.key === mode)!
  const peak = series.rows.find(row => row.value !== null && row.value === series.max)
  const width = 720, height = 260
  const barWidth = Math.min(42, width / Math.max(1, series.calendarDays) * 0.76)
  return <section className="daily-report" aria-label="Обзор анализа по дням">
    <div className="daily-report-layout">
      <div className="daily-main">
        <div className="daily-controls">
          <h3 id="activity-title">Публикации и накопленный отклик</h3>
          <div className="daily-field"><label htmlFor={selectId}>Показатель</label>
            <select id={selectId} value={mode} onChange={event => setMode(event.target.value as DailyMode)}>
              {modes.map(item => <option key={item.key} value={item.key}
                disabled={item.key !== 'posts' && !days.some(day => day[item.key as Exclude<DailyMode, 'posts'>] !== null)}>
                {item.label}
              </option>)}
            </select>
          </div>
        </div>
        {series.available ? <figure className="daily-figure">
          <p className="daily-unit">{selected.unit}</p>
          <div className="daily-chart">
            <div className="daily-axis" aria-hidden="true"><span>{integer.format(series.max!)}</span><span>0</span></div>
            <svg viewBox={`0 0 ${width} ${height}`} preserveAspectRatio="none" role="img" aria-labelledby={`${titleId} ${descriptionId}`}>
              <title id={titleId}>{selected.label} по датам публикации UTC</title>
              <desc id={descriptionId}>Календарная шкала. Максимум среди наблюдаемых дат: {series.max!.toString()}. Пропущенные даты и недоступные счётчики не заменяются нулём. Точные значения в таблице активности.</desc>
              {[0, 0.5, 1].map(fraction => <line key={fraction} className="daily-grid" x1={0} x2={width} y1={height * fraction} y2={height * fraction} />)}
              {series.rows.filter(row => row.value !== null).map(row => row.value === 0n
                ? <circle key={row.day.date} className="daily-zero" cx={row.position * width} cy={height - 1} r={1.5}><title>{row.day.date}: наблюдаемый ноль</title></circle>
                : <rect key={row.day.date} className="daily-bar" data-date={row.day.date}
                  x={row.position * width - barWidth / 2} y={height * (1 - row.ratio)} width={barWidth} height={height * row.ratio}>
                  <title>{row.day.date}: {integer.format(row.value!)} шт.</title>
                </rect>)}
            </svg>
          </div>
          <div className="daily-dates" aria-hidden="true"><span>{series.rows[0]?.day.date}</span><span>{series.rows.at(-1)?.day.date}</span></div>
          <figcaption>По горизонтали — даты публикации UTC. {mode === 'posts' ? 'Столбец — число публикаций за дату.' : 'Столбец — сумма накопленных счётчиков у публикаций этой даты, а не новые реакции за день.'} Разрыв не означает нулевую активность.</figcaption>
        </figure> : <p className="empty-inline" role="status">Дневные значения недоступны. Остальные разделы содержат сохранённые результаты и предупреждения.</p>}
      </div>
      <aside className="daily-reading" aria-labelledby="daily-reading-title">
        <h3 id="daily-reading-title">Как читать этот график</h3>
        <p>Это наблюдения из сохранённого расчёта. {mode === 'posts'
          ? 'Основной показатель — число публикаций за дату.'
          : `Выбранный показатель — «${selected.label}»: сумма доступных счётчиков публикаций за дату, а не реакции, произошедшие в этот день.`}</p>
        <dl className="daily-estimates" aria-live="polite" aria-atomic="true">
          <div><dt>Сумма по доступным датам, шт.</dt><dd>{series.available ? integer.format(series.total) : 'Нет данных'}</dd></div>
          <div><dt>Даты с доступным показателем</dt><dd>{series.available} из {days.length}</dd></div>
        </dl>
        {peak && <p className="daily-peak">Максимум среди наблюдаемых дат: <strong>{integer.format(series.max!)} шт.</strong> Первая дата с этим значением — {peak.day.date} UTC.</p>}
        <p className="daily-caution">Дата без записей не доказывает отсутствия публикаций. Счётчики накоплены к моменту наблюдения; график не доказывает влияние текста на отклик или полноту истории.</p>
        <button type="button" className="daily-table-link" aria-controls={tableId} onClick={() => {
          if (!details.current) return
          details.current.open = true
          details.current.querySelector('summary')?.focus()
        }}>Проверить значения по датам</button>
      </aside>
    </div>
    <details className="data-details daily-data" id={tableId} ref={details}>
      <summary>Таблица активности ({days.length} дат)</summary>
      <div className="table-scroll" tabIndex={0} role="region" aria-label="Активность по дням">
        <table><caption className="sr-only">Публикации и доступные счётчики по датам UTC из сохранённого отчёта</caption>
          <thead><tr><th scope="col">Дата публикации UTC</th><th scope="col">Публикации, шт.</th><th scope="col">Нравится накоплено, шт.</th><th scope="col">Ответы накоплено, шт.</th><th scope="col">Репосты накоплено, шт.</th></tr></thead>
          <tbody>{series.rows.map(({ day }) => <tr key={day.date}><th scope="row">{day.date}</th><td>{number(day.count)}</td><td>{exactCount(day.likes)}</td><td>{exactCount(day.replies)}</td><td>{exactCount(day.reposts)}</td></tr>)}</tbody>
        </table>
      </div>
    </details>
  </section>
}
