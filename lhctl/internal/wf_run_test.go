package internal

import (
	"context"
	"testing"

	"github.com/littlehorse-enterprises/littlehorse/sdk-go/lhproto"
	"github.com/littlehorse-enterprises/littlehorse/sdk-go/littlehorse"
	"google.golang.org/grpc"
	"google.golang.org/protobuf/proto"
	"google.golang.org/protobuf/types/known/emptypb"
)

type deleteWfRunClient struct {
	lhproto.LittleHorseClient
	request *lhproto.DeleteWfRunRequest
}

func (c *deleteWfRunClient) DeleteWfRun(_ context.Context, req *lhproto.DeleteWfRunRequest, _ ...grpc.CallOption) (*emptypb.Empty, error) {
	c.request = req
	return &emptypb.Empty{}, nil
}

func TestDeleteWfRunCommand(t *testing.T) {
	previousClient, previousConfig := globalClient, globalConfig
	t.Cleanup(func() { globalClient, globalConfig = previousClient, previousConfig })
	parent := &lhproto.WfRunId{Id: "parent"}
	child := &lhproto.WfRunId{Id: "child", ParentWfRunId: parent}
	for _, tc := range []struct {
		arg  string
		want *lhproto.WfRunId
	}{
		{arg: "parent", want: parent},
		{arg: "parent_child", want: child},
		{arg: "parent_child_grandchild", want: &lhproto.WfRunId{Id: "grandchild", ParentWfRunId: child}},
	} {
		t.Run(tc.arg, func(t *testing.T) {
			fake := &deleteWfRunClient{}
			var client lhproto.LittleHorseClient = fake
			globalClient, globalConfig = &client, &littlehorse.LHConfig{}
			deleteWfRunCmd.Run(deleteWfRunCmd, []string{tc.arg})
			if !proto.Equal(tc.want, fake.request.GetId()) {
				t.Fatalf("got %v, want %v", fake.request.GetId(), tc.want)
			}
		})
	}
}
