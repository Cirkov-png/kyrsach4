import { randomUUID } from 'node:crypto'
import { readFile } from 'node:fs/promises'
import AxeBuilder from '@axe-core/playwright'
import { expect, test, type Page } from '@playwright/test'

/** Artificial observations for pipeline verification; never research evidence. */
function syntheticArchive(profileId: string) {
  return {
    schemaVersion: 1,
    datasetKind: 'synthetic',
    origin: { platform: 'archive', authority: 'local', profileExternalId: profileId },
    posts: Array.from({ length: 18 }, (_, i) => ({
      externalId: `synthetic-${i}`,
      publishedAt: new Date(Date.UTC(2026, 0, i + 1, i % 12)).toISOString(),
      text: i % 2 ? `Учёба программирование Java database algorithm ${'код '.repeat(i + 1)}` : `Поход природа forest walking river ${'лес '.repeat(i + 1)}`,
      language: null,
      hashtags: i === 0 ? null : [i % 2 ? 'учёба' : 'природа'],
      metricsObservedAt: '2026-03-01T00:00:00Z',
      metrics: { likes: i * 2, replies: i % 3 === 0 ? null : i % 4, reposts: i % 2 },
    })),
  }
}

async function assertAccessible(page: Page) {
  const { violations } = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21aa']).analyze()
  expect(violations.map(({ id, impact, nodes }) => ({ id, impact, targets: nodes.map((node) => node.target) }))).toEqual([])
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
}

test('real registration, consent, import, analysis, persisted report and exports', async ({ page, request }, testInfo) => {
  const unique = randomUUID()
  const email = `e2e-${unique}@example.test`
  const password = randomUUID()
  const profile = `Искусственный-пример-${unique.slice(0, 8)}`
  let token = ''
  const browserErrors: string[] = []
  const apiErrors: string[] = []
  page.on('pageerror', (error) => browserErrors.push(error.message))
  page.on('console', (message) => {
    if (message.type() === 'error' && !/Failed to load resource:.*401/.test(message.text())) browserErrors.push(message.text())
  })
  page.on('response', (response) => {
    if (response.status() >= 400 && new URL(response.url()).pathname.startsWith('/api/')) {
      // Initial unauthenticated session restoration is expected, other errors are defects.
      if (!(response.status() === 401 && new URL(response.url()).pathname === '/api/auth/refresh')) {
        apiErrors.push(`${response.status()} ${new URL(response.url()).pathname}`)
      }
    }
  })

  try {
    await page.goto('/')
    await page.getByRole('button', { name: 'Создать аккаунт', exact: true }).click()
    await page.getByLabel('Имя профиля', { exact: true }).fill('Искусственный тест')
    await page.getByLabel('Электронная почта', { exact: true }).fill(email)
    await page.getByLabel('Пароль', { exact: true }).fill(password)
    const registration = page.waitForResponse((response) => response.url().endsWith('/api/auth/register') && response.request().method() === 'POST')
    await page.getByRole('button', { name: 'Зарегистрироваться', exact: true }).click()
    const registered = await registration
    expect(registered.status()).toBe(201)
    token = (await registered.json()).accessToken
    await expect(page.getByRole('button', { name: 'Выйти', exact: true })).toBeVisible()

    await page.getByRole('link', { name: 'Согласия', exact: true }).click()
    const analysisConsent = page.getByRole('region', { name: 'Анализ данных', exact: true })
    await analysisConsent.getByRole('button', { name: 'Дать согласие', exact: true }).click()
    await expect(analysisConsent.getByText('Действует', { exact: true })).toBeVisible()
    await assertAccessible(page)

    await page.getByRole('link', { name: 'Источники', exact: true }).click()
    await page.getByText('Загрузить JSON-архив', { exact: true }).click()
    await page.getByLabel('Файл архива', { exact: true }).setInputFiles({
      name: 'synthetic-test.json', mimeType: 'application/json', buffer: Buffer.from(JSON.stringify(syntheticArchive(profile))),
    })
    const imported = page.waitForResponse((response) => response.url().endsWith('/api/sources/import'))
    await page.getByRole('button', { name: 'Импортировать архив', exact: true }).click()
    const importResponse = await imported
    expect(importResponse.status()).toBe(200)
    const sourceId: string = (await importResponse.json()).source.id
    await expect(page.getByText(profile, { exact: true }).first()).toBeVisible()
    await assertAccessible(page)
    // Axe may leave the keyboard-only skip link focused; capture the resting view.
    await page.evaluate(() => { if (document.activeElement instanceof HTMLElement) document.activeElement.blur(); window.scrollTo(0, 0) })
    await page.screenshot({ path: testInfo.outputPath('sources.png'), fullPage: true })

    await page.getByRole('link', { name: 'Анализы', exact: true }).click()
    await page.getByLabel('Источник', { exact: true }).selectOption(sourceId)
    const queuedResponse = page.waitForResponse((response) => response.url().endsWith('/api/analyses') && response.request().method() === 'POST')
    await page.getByRole('button', { name: 'Запустить анализ', exact: true }).click()
    const queued = await queuedResponse
    expect(queued.status()).toBe(202)
    const job = await queued.json()
    await expect.poll(async () => {
      const response = await request.get(`/api/analyses/${job.id}`, { headers: { Authorization: `Bearer ${token}` } })
      expect(response.status()).toBe(200)
      return (await response.json()).status
    }, { timeout: 90_000, intervals: [250, 500, 1000] }).toBe('COMPLETED')
    await expect(page.getByRole('heading', { name: /Отчёт/ })).toBeVisible({ timeout: 30_000 })
    await expect(page.getByRole('article', { name: /Отчёт/ }).getByText('Искусственные данные', { exact: true })).toBeVisible()
    await assertAccessible(page)
    await page.evaluate(() => { if (document.activeElement instanceof HTMLElement) document.activeElement.blur(); window.scrollTo(0, 0) })
    await page.screenshot({ path: testInfo.outputPath('report.png'), fullPage: true })

    await page.reload()
    await expect(page.getByRole('button', { name: 'Выйти', exact: true })).toBeVisible()
    await expect(page.getByRole('heading', { name: /Отчёт/ })).toBeVisible()
    // Same SPA route, different job query: URL navigation must select the corresponding snapshot.
    const otherResponse = await request.post('/api/analyses', {
      headers: { Authorization: `Bearer ${token}` }, data: { sourceId, maxClusters: 3 },
    })
    expect(otherResponse.status()).toBe(202)
    const other = await otherResponse.json()
    await expect.poll(async () => (await (await request.get(`/api/analyses/${other.id}`, {
      headers: { Authorization: `Bearer ${token}` },
    })).json()).status, { timeout: 90_000 }).toBe('COMPLETED')
    await page.evaluate(id => { location.hash = '#analyses?job=' + id }, other.id)
    await expect(page.locator('.saved-report .technical-id')).toHaveText(other.id)
    await page.evaluate(() => { location.hash = '#analyses' })
    await expect(page.locator('.saved-report')).toHaveCount(0)
    await page.evaluate(id => { location.hash = '#analyses?job=' + id }, job.id)
    await expect(page.locator('.saved-report .technical-id')).toHaveText(job.id)
    for (const format of ['JSON', 'CSV']) {
      const downloaded = page.waitForEvent('download')
      await page.getByRole('button', { name: `Скачать ${format}`, exact: true }).click()
      const download = await downloaded
      expect(download.suggestedFilename()).toMatch(new RegExp(`\\.${format.toLowerCase()}$`))
      const path = await download.path()
      expect(path).toBeTruthy()
      const body = await readFile(path!, 'utf8')
      if (format === 'JSON') {
        const exported = JSON.parse(body)
        expect(exported.id).toBe(job.id)
        expect(exported.result.jobId).toBe(job.id)
        expect(exported.coverage).toBe('UNKNOWN')
        expect(exported.partial).toBe(false)
      }
      else expect(body).toContain('UNKNOWN')
    }
    await page.getByRole('link', { name: 'Анализы', exact: true }).click()
    await expect(page.getByText('Готов', { exact: true }).first()).toBeVisible()
    await assertAccessible(page)

    await page.getByRole('link', { name: 'Обзор', exact: true }).click()
    await expect(page.getByRole('heading', { name: 'Рабочие данные', exact: true })).toBeVisible()
    await expect(page.getByText(profile, { exact: true }).first()).toBeVisible()
    await assertAccessible(page)
    await page.evaluate(() => { if (document.activeElement instanceof HTMLElement) document.activeElement.blur(); window.scrollTo(0, 0) })
    await page.screenshot({ path: testInfo.outputPath('overview.png'), fullPage: true })

    await page.getByRole('link', { name: 'Профиль', exact: true }).click()
    await page.getByLabel('Имя профиля', { exact: true }).fill('Проверенный профиль')
    await page.getByRole('button', { name: 'Сохранить', exact: true }).click()
    await expect(page.getByText('Изменения сохранены.', { exact: true })).toBeVisible()
    await page.getByRole('button', { name: 'Выйти', exact: true }).click()
    await expect(page.getByRole('heading', { name: 'Войти в кабинет', exact: true })).toBeVisible()
    await page.getByLabel('Электронная почта', { exact: true }).fill(email)
    await page.getByLabel('Пароль', { exact: true }).fill(password)
    const login = page.waitForResponse((response) => response.url().endsWith('/api/auth/login'))
    await page.getByRole('button', { name: 'Войти', exact: true }).click()
    token = (await (await login).json()).accessToken
    await expect(page.getByRole('button', { name: 'Выйти', exact: true })).toBeVisible()

    await page.getByRole('link', { name: 'Источники', exact: true }).click()
    await page.getByRole('button', { name: 'Публикации', exact: true }).click()
    await expect(page.getByRole('heading', { name: 'Сводка по выборке', exact: true })).toBeVisible()
    await page.getByLabel('Поиск по тексту', { exact: true }).fill('programming-does-not-exist')
    await page.getByRole('button', { name: 'Применить', exact: true }).click()
    await expect(page.getByText('По этим фильтрам публикаций нет.', { exact: true })).toBeVisible()
    await page.getByRole('button', { name: 'Сбросить', exact: true }).click()
    await expect(page.getByText('По этим фильтрам публикаций нет.', { exact: true })).toBeHidden()
    await expect(page.locator('.publication-card')).toHaveCount(18)
    await assertAccessible(page)
    await page.getByRole('button', { name: '← К источникам', exact: true }).click()
    await page.getByRole('button', { name: 'Удалить источник', exact: true }).click()
    await page.getByRole('dialog').getByRole('button', { name: 'Удалить', exact: true }).click()
    await expect(page.getByText('Источник, публикации, связанные задания и отчёты удалены.', { exact: true })).toBeVisible()

    await page.getByRole('link', { name: 'Согласия', exact: true }).click()
    await page.getByRole('region', { name: 'Анализ данных', exact: true }).getByRole('button', { name: 'Отозвать согласие', exact: true }).click()
    await expect(page.getByRole('region', { name: 'Анализ данных', exact: true }).getByText('Отозвано', { exact: true })).toBeVisible()
    await page.getByRole('link', { name: 'Профиль', exact: true }).click()
    await page.getByRole('button', { name: 'Удалить аккаунт', exact: true }).click()
    await page.getByLabel('Текущий пароль для удаления', { exact: true }).fill(password)
    const deletion = page.waitForResponse((response) => response.url().endsWith('/api/me') && response.request().method() === 'DELETE')
    await page.getByRole('button', { name: 'Удалить аккаунт и данные', exact: true }).click()
    expect((await deletion).status()).toBe(204)
    token = ''
    await expect(page.getByRole('heading', { name: 'Войти в кабинет', exact: true })).toBeVisible()
    expect(browserErrors).toEqual([])
    expect(apiErrors).toEqual([])
  } finally {
    if (token) {
      // Reload/logout can invalidate the original JWT; acquire a fresh owner session for cleanup.
      const cleanupLogin = await request.post('/api/auth/login', { data: { email, password } })
      expect(cleanupLogin.status()).toBe(200)
      const cleanupToken: string = (await cleanupLogin.json()).accessToken
      const deleted = await request.delete('/api/me', { headers: { Authorization: `Bearer ${cleanupToken}` }, data: { password } })
      expect(deleted.status(), 'Delete only this disposable test account').toBe(204)
    }
  }
})
