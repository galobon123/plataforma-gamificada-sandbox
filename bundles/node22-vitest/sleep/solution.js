// Duerme 60 segundos sin consumir CPU: solo el reloj de pared lo detiene.
export function sleepSixtySeconds() {
    return new Promise((resolve) => setTimeout(resolve, 60000));
}
