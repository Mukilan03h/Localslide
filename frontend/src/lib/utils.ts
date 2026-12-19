import { clsx, type ClassValue } from 'clsx'
import { twMerge } from 'tailwind-merge'

/** True inside the Android app, which adds "LocalSlideApp" to its user agent. */
export const PHONE = typeof navigator !== 'undefined' && navigator.userAgent.includes('LocalSlideApp')
/** The word for the device the app runs on, for sentences like "stays on this computer". */
export const DEVICE = PHONE ? 'phone' : 'computer'

export function cn(...inputs: ClassValue[]) {
  return twMerge(clsx(inputs))
}
