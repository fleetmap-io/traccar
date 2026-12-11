# [Traccar](https://www.traccar.org)

## Overview

Traccar is an open source GPS tracking system. This repository contains Java-based back-end service. It supports more than 170 GPS protocols and more than 1500 models of GPS tracking devices. Traccar can be used with any major SQL database system. It also provides easy to use [REST API](https://www.traccar.org/traccar-api/).

Other parts of Traccar solution include:

- [Traccar web app](https://github.com/traccar/traccar-web)
- [Traccar Manager Android app](https://github.com/traccar/traccar-manager-android)
- [Traccar Manager iOS app](https://github.com/traccar/traccar-manager-ios)

There is also a set of mobile apps that you can use for tracking mobile devices:

- [Traccar Client Android app](https://github.com/traccar/traccar-client-android)
- [Traccar Client iOS app](https://github.com/traccar/traccar-client-ios)

## Features

Some of the available features include:

- Real-time GPS tracking
- Driver behaviour monitoring
- Detailed and summary reports
- Geofencing functionality
- Alarms and notifications
- Account and device management
- Email and SMS support

## Build

Please read [build from source documentation](https://www.traccar.org/build/) on the official website.

## Statistics database upgrade

Before deploying this version to an existing database, check whether `tc_statistics.protocols` exists.
If it is missing, apply the existing `schema/changelog-4.10.xml` migration, or run the following
on the primary database:

```sql
ALTER TABLE tc_statistics ADD COLUMN protocols VARCHAR(4096) NULL;
```

Apply the change before starting the updated server. The column stores daily counts of active
devices per protocol. The existing geocoder counter includes exact-coordinate cache hits.

The statistics `attributes` include daily `geocoderProviderRequests`, `geocoderProviderFailures`, `geocoderCacheHits` and
`geocoderAddressReuses`. Provider requests count successful primary provider network requests that
return a usable address; failed requests, fallback requests, and cache hits are excluded. Cache hits
count exact-coordinate matches; address reuses count positions that use the
previous device address without a lookup. Provider and cache counts also include non-position
lookups, so they are not necessarily a breakdown of the existing position-only counter.
Provider failures count failed requests, invalid responses and responses without a usable address,
including failed primary requests followed by a successful fallback. Cached empty results do not
count as new provider failures.

With `metrics.statsd.enable` enabled, the server sends ten-second count deltas to the local
CloudWatch agent over UDP. The agent publishes one-minute aggregates in the `CWAgent` namespace:
`geocoder_main_success`, `geocoder_fallback_success`, `geocoder_fallback_error`, `geocoder_cache_hits`, and
`geocoder_address_reuses`, each tagged
with the agent's default hostname dimension. Divide the one-minute sum by 60 for average requests per
second; one-second peaks are not available. UDP is best-effort, and the daily database totals can
be used as a cross-check. The daily database attribute remains `geocoderProviderRequests`; older
values of that attribute and the former `geocoder_provider_requests` metric counted provider attempts
rather than successful primary requests. The fallback metrics count network responses with usable
addresses and fallback failures respectively, excluding cache hits. The former
`geocoder_provider_failures` metric counted failures across both primary and fallback providers; the
daily `geocoderProviderFailures` attribute retains that combined count.

For the `custom` geocoder, `geocoder.fallbackUrl` configures the Pelias API base URL. The Hetzner
deployment reads it from the GitHub Actions variable `GEOCODER_FALLBACK_URL`. The fallback calls
its `/reverse` endpoint and uses the first result's label. Without a configured fallback URL, the
custom geocoder has no fallback. An HTTP endpoint sends coordinates without transport encryption.


## Team

- Anton Tananaev ([anton@traccar.org](mailto:anton@traccar.org))
- Andrey Kunitsyn ([andrey@traccar.org](mailto:andrey@traccar.org))

## License

    Apache License, Version 2.0

    Licensed under the Apache License, Version 2.0 (the "License");
    you may not use this file except in compliance with the License.
    You may obtain a copy of the License at

        http://www.apache.org/licenses/LICENSE-2.0

    Unless required by applicable law or agreed to in writing, software
    distributed under the License is distributed on an "AS IS" BASIS,
    WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
    See the License for the specific language governing permissions and
    limitations under the License.
