import { test, expect } from '@playwright/test'

test('SOA local: nhận lại kết quả sau khi phản hồi chậm', async ({ page, request }) => {
  test.skip(process.env.SOA_LIVE !== '1', 'Chỉ chạy trên ba dịch vụ demo local')
  const origin = 'http://127.0.0.1:5180'
  const api = origin + '/api'
  const login = await request.post(api + '/v1/auth/login', { data: {
    email: 'customer@smashcourt.vn', password: '123456',
  } })
  const token = (await login.json()).data.accessToken
  const headers = { Authorization: 'Bearer ' + token }
  const date = new Date(Date.now() + 8 * 86400000).toISOString().slice(0, 10)
  const schedule = await request.get(api + '/courts/4/availability?date=' + date)
  const slot = (await schedule.json()).data.slots.find((s: {available: boolean}) => s.available)
  const hold = await request.post(api + '/bookings', { headers, data: {
    courtId: 4, bookingDate: date, startTime: slot.startTime, endTime: slot.endTime,
  } })
  expect(hold.status()).toBe(201)
  const id = (await hold.json()).data.id
  await page.addInitScript(value => localStorage.setItem('smashcourt_auth_token', value), token)
  await page.goto(origin + '/checkout/' + id)
  const modal = page.getByRole('dialog', { name: 'Thanh toán', exact: true })
  await modal.getByRole('button', { name: 'Phản hồi chậm' }).click()
  await expect(modal.getByText('Đã xác nhận thanh toán thành công!')).toBeVisible({ timeout: 15000 })
  await page.reload()
  const confirmed = await request.get(api + '/bookings/' + id, { headers })
  expect((await confirmed.json()).data.status).toBe('CONFIRMED')
})
