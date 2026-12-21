# SPDX-License-Identifier: Apache-2.0
#
# The OpenSearch Contributors require contributions made to
# this file be licensed under the Apache-2.0 license or a
# compatible open source license.

import json


class IndexNames:
    """The indices to create, divided between the clients. They are empty: the cost of a scrape depends on their number."""

    def __init__(self, workload, params, first=0, step=1, **kwargs):
        self.workload = workload
        self._params = params
        self.next = first
        self.step = step
        self.infinite = False

    def partition(self, partition_index, total_partitions):
        return IndexNames(self.workload, self._params, partition_index, total_partitions)

    def params(self):
        if self.next >= self._params["count"]:
            raise StopIteration()
        name = f"application-logs-{self.next:06d}"
        self.next += self.step
        return {"index": name}


async def create_index(opensearch, params):
    await opensearch.indices.create(
        index=params["index"],
        body={"settings": {"number_of_shards": 1, "number_of_replicas": 1}},
        params={"wait_for_active_shards": "0"},
    )


async def create_search_index(opensearch, params):
    """A small index with the same documents in every run."""
    await opensearch.indices.create(
        index="benchmark-search", body={"settings": {"number_of_shards": 2, "number_of_replicas": 1}}
    )
    lines = []
    for i in range(params["documents"]):
        lines.append('{"index":{}}')
        lines.append(json.dumps({"status": 200 + i % 5, "bytes": i * 37 % 10_000, "message": f"GET /page/{i % 97} from host {i % 13}"}))
    for start in range(0, len(lines), 10_000):
        response = await opensearch.bulk(index="benchmark-search", body="\n".join(lines[start:start + 10_000]) + "\n")
        if response["errors"]:
            raise RuntimeError("Some documents were not indexed")
    await opensearch.indices.refresh(index="benchmark-search")


def register(registry):
    registry.register_param_source("index-names", IndexNames)
    registry.register_runner("create-empty-index", create_index, async_runner=True)
    registry.register_runner("create-search-index", create_search_index, async_runner=True)
