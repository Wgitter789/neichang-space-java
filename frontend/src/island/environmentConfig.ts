export type WeatherState = 'sunny' | 'cloudy' | 'lightRain' | 'afterRain';
export type TimeOfDay = 'day' | 'sunset' | 'night';
export interface EnvironmentConfig { weather: WeatherState; timeOfDay: TimeOfDay }
export type RGB = [number, number, number];
export const weatherPresets = {
  sunny: { label: '晴天', light: 1, ambient: 1, cloud: 0, rain: 0, wetness: 0, wind: .8, tint: [1,1,1] as RGB },
  cloudy: { label: '多云', light: .49, ambient: .96, cloud: 1, rain: 0, wetness: 0, wind: .65, tint: [.83,.89,.95] as RGB },
  lightRain: { label: '细雨', light: .38, ambient: .86, cloud: 1, rain: .32, wetness: .7, wind: .6, tint: [.76,.84,.94] as RGB },
  afterRain: { label: '雨后', light: .92, ambient: 1.06, cloud: .65, rain: 0, wetness: .45, wind: .5, tint: [.94,1,1] as RGB },
} satisfies Record<WeatherState, object>;
export const timePresets = {
  day: { label: '白天', skyTop: [.58,.78,.91] as RGB, skyBottom: [.87,.91,.86] as RGB, key: [1,.88,.71] as RGB, light: 3.1, ambient: 1.9, window: .6, stars: 0, position: [-12,22,9] as RGB },
  sunset: { label: '黄昏', skyTop: [.44,.44,.68] as RGB, skyBottom: [.99,.72,.56] as RGB, key: [1,.56,.32] as RGB, light: 2.4, ambient: 1.35, window: 2.4, stars: 0, position: [-18,10,7] as RGB },
  night: { label: '夜晚', skyTop: [.055,.09,.21] as RGB, skyBottom: [.20,.29,.43] as RGB, key: [.62,.73,1] as RGB, light: 1.15, ambient: 1.45, window: 4, stars: 1, position: [7,20,-8] as RGB },
} satisfies Record<TimeOfDay, object>;
export function resolveEnvironment(config: EnvironmentConfig) {
  const w = weatherPresets[config.weather], t = timePresets[config.timeOfDay];
  const tint = (c: RGB): RGB => c.map((v,i) => v*w.tint[i]) as RGB;
  return { skyTop: tint(t.skyTop), skyBottom: tint(t.skyBottom), key: t.key, keyPosition: t.position,
    light: t.light*w.light, ambient: t.ambient*w.ambient, window: t.window,
    cloud: w.cloud, rain: w.rain, wetness: w.wetness, wind: w.wind,
    stars: t.stars*(config.weather === 'lightRain' ? .05 : config.weather === 'cloudy' ? .3 : 1) };
}
export const featuredCombinations: (EnvironmentConfig & {label:string})[] = [
  {weather:'sunny',timeOfDay:'day',label:'晴日庭院'},
  {weather:'cloudy',timeOfDay:'day',label:'云间慢时光'},
  {weather:'lightRain',timeOfDay:'sunset',label:'暮色细雨'},
  {weather:'afterRain',timeOfDay:'day',label:'雨后初晴'},
  {weather:'sunny',timeOfDay:'night',label:'星夜暖灯'},
];
