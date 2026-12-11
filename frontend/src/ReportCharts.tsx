import { useId } from 'react'
import { featureLabels, metricLabels, type ActivityDay, type Correlation } from './analysisApi'
import { exactCount, number } from './analysisUtils'

export function ActivityChart({ days }: { days: ActivityDay[] }) {
  const titleId = useId()
  const max = Math.max(1, ...days.map((day) => day.count))
  const width = 720
  const step = width / Math.max(1, days.length)
  return (
    <figure className="activity-figure">
      <div className="activity-chart">
      <div className="activity-axis" aria-hidden="true"><span>{number(max)}</span><span>{max % 2 === 0 ? number(max / 2) : ''}</span><span>0</span></div>
      <svg viewBox={`0 0 ${width} 160`} preserveAspectRatio="none" role="img" aria-labelledby={titleId}>
        <title id={titleId}>Число публикаций по дням UTC. Максимум за день: {max}. Точные значения в таблице ниже.</title>
        {[0, 0.5, 1].map((fraction) => <g key={fraction}>
          <line className="chart-grid" x1="0" x2="720" y1={160 - fraction * 160} y2={160 - fraction * 160} />
        </g>)}
        {days.map((day, index) => <rect key={day.date} className="activity-bar"
          x={index * step + step * 0.12} y={160 - day.count / max * 160}
          width={Math.max(0.5, step * 0.76)} height={day.count / max * 160}>
          <title>{day.date}: {day.count} публ.</title>
        </rect>)}
      </svg>
      </div>
      <div className="activity-date-labels" aria-hidden="true"><span>{days[0]?.date}</span>{days.length > 1 && <span>{days[days.length - 1]?.date}</span>}</div>
      <figcaption>Каждый столбец — дата в сохранённом отчёте. Дни без записей могут отсутствовать.</figcaption>
      <details className="data-details">
        <summary>Таблица активности · {days.length} дат</summary>
        <div className="table-scroll" tabIndex={0} role="region" aria-label="Активность по дням">
          <table><caption className="sr-only">Публикации и доступные реакции за каждую дату UTC</caption>
            <thead><tr><th scope="col">Дата UTC</th><th scope="col">Публикации</th><th scope="col">Нравится</th><th scope="col">Ответы</th><th scope="col">Репосты</th></tr></thead>
            <tbody>{days.map((day) => <tr key={day.date}><th scope="row">{day.date}</th><td>{number(day.count)}</td><td>{exactCount(day.likes)}</td><td>{exactCount(day.replies)}</td><td>{exactCount(day.reposts)}</td></tr>)}</tbody>
          </table>
        </div>
      </details>
    </figure>
  )
}

function probability(value: number) { return value > 0 && value < 0.001 ? '< 0,001' : number(value) }

export function CorrelationTable({ items }: { items: Correlation[] }) {
  if (!items.length) return <p className="empty-inline">Для оценки связей нет пригодных пар признаков. Нужно не менее пяти наблюдений с изменяющимися значениями; проверьте предупреждения отчёта.</p>
  return <div className="table-scroll" tabIndex={0} role="region" aria-label="Коэффициенты корреляции">
    <table className="correlation-table">
      <caption className="sr-only">Связи Спирмена с поправкой Бенджамини — Хохберга</caption>
      <thead><tr><th scope="col">Признак и показатель</th><th scope="col">ρ Спирмена</th><th scope="col">n</th><th scope="col">p</th><th scope="col">q (BH)</th><th scope="col">Результат</th></tr></thead>
      <tbody>{items.map((item) => <tr key={`${item.feature}-${item.metric}`}>
        <th scope="row">{featureLabels[item.feature]}<span className="cell-secondary">{metricLabels[item.metric]}</span></th>
        <td><span className="rho-value">{number(item.rho)}</span><svg className="rho-plot" viewBox="0 0 100 8" role="img" aria-label={`Шкала от −1 до 1: ${number(item.rho)}`}>
          <line x1="1" x2="99" y1="4" y2="4" className="rho-axis" /><line x1="50" x2="50" y1="0" y2="8" className="rho-axis" />
          <circle cx={50 + item.rho * 47} cy="4" r="3" className="rho-dot" />
        </svg></td>
        <td>{item.n}</td><td>{probability(item.pValue)}</td><td>{probability(item.qValue)}</td>
        <td>{item.significant ? 'Значимо, q ≤ 0,05' : 'Не подтверждено'}</td>
      </tr>)}</tbody>
    </table>
  </div>
}
